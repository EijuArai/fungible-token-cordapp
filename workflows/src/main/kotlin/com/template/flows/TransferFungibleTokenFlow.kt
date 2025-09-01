package com.template.flows

import co.paralleluniverse.fibers.Suspendable
import com.r3.corda.lib.accounts.workflows.services.KeyManagementBackedAccountService
import com.template.contracts.FungibleTokenContract
import com.template.states.FungibleToken
import net.corda.core.contracts.Command
import net.corda.core.flows.CollectSignaturesFlow
import net.corda.core.flows.FinalityFlow
import net.corda.core.flows.FlowException
import net.corda.core.flows.FlowLogic
import net.corda.core.flows.FlowSession
import net.corda.core.flows.InitiatedBy
import net.corda.core.flows.InitiatingFlow
import net.corda.core.flows.ReceiveFinalityFlow
import net.corda.core.flows.SignTransactionFlow
import net.corda.core.flows.StartableByRPC
import net.corda.core.node.services.Vault
import net.corda.core.node.services.vault.QueryCriteria
import net.corda.core.transactions.SignedTransaction
import net.corda.core.transactions.TransactionBuilder
import net.corda.core.utilities.ProgressTracker

/**
 * Transfers ownership of an existing FungibleToken from one account to another.
 * Selection is based on the (symbol, currentOwner, issuer) tuple.
 * After transfer, issuer remains unchanged, owner changes to newOwner.
 * Assumptions: flow initiated by currentOwner's host node; both accounts are visible to that node.
 */
@StartableByRPC
@InitiatingFlow
class TransferFungibleTokenFlow(
    private val symbol: String,
    private val currentOwner: String,
    private val newOwner: String,
    private val issuer: String,
) : FlowLogic<SignedTransaction>() {
    companion object {
        object RETRIEVING : ProgressTracker.Step("Retrieving accounts and token state")

        object BUILDING : ProgressTracker.Step("Building transfer transaction")

        object VERIFYING : ProgressTracker.Step("Verifying transaction")

        object SIGNING : ProgressTracker.Step("Signing transaction")

        object COLLECTING : ProgressTracker.Step("Collecting counterparty signature(s)")

        object FINALISING : ProgressTracker.Step("Finalising transaction")

        fun tracker() = ProgressTracker(RETRIEVING, BUILDING, VERIFYING, SIGNING, COLLECTING, FINALISING)
    }

    override val progressTracker: ProgressTracker = tracker()

    @Suspendable
    override fun call(): SignedTransaction {
        progressTracker.currentStep = RETRIEVING
        val accountService = serviceHub.cordaService(KeyManagementBackedAccountService::class.java)

        val issuerInfo =
            accountService
                .accountInfo(issuer)
                .singleOrNull()
                ?.state
                ?.data
                ?: throw FlowException("Issuer account '$issuer' not found")
        val currentOwnerInfo =
            accountService
                .accountInfo(currentOwner)
                .singleOrNull()
                ?.state
                ?.data
                ?: throw FlowException("Current owner account '$currentOwner' not found")
        if (currentOwnerInfo.host != ourIdentity) {
            throw FlowException("Flow must be initiated on current owner host node")
        }
        val newOwnerInfo =
            accountService
                .accountInfo(newOwner)
                .singleOrNull()
                ?.state
                ?.data
                ?: throw FlowException("New owner account '$newOwner' not found")
        if (newOwnerInfo == currentOwnerInfo) {
            throw FlowException("New owner must differ from current owner for transfer")
        }

        // Query candidate token states
        val criteria = QueryCriteria.VaultQueryCriteria(status = Vault.StateStatus.UNCONSUMED)
        val candidates =
            serviceHub.vaultService
                .queryBy(FungibleToken::class.java, criteria)
                .states
                .filter { it.state.data.symbol == symbol && it.state.data.owner == currentOwnerInfo && it.state.data.issuer == issuerInfo }
        if (candidates.isEmpty()) throw FlowException("No matching token state found to transfer")
        if (candidates.size > 1) throw FlowException("Multiple matching token states found; transfer is ambiguous")
        val inputStateAndRef = candidates.single()
        val inputState = inputStateAndRef.state.data

        progressTracker.currentStep = BUILDING
        val notary = inputStateAndRef.state.notary
        val outputState =
            inputState.copy(
                owner = newOwnerInfo,
                participants =
                    listOf(
                        currentOwnerInfo.host,
                        newOwnerInfo.host,
                    ),
                // ensure both hosts participate
            )

        val requiredSigners =
            listOf(currentOwnerInfo.host.owningKey, newOwnerInfo.host.owningKey).distinct()
        val command = Command(FungibleTokenContract.Commands.Transfer(), requiredSigners)

        val txBuilder =
            TransactionBuilder(notary)
                .addInputState(inputStateAndRef)
                .addOutputState(outputState, FungibleTokenContract.ID)
                .addCommand(command)

        progressTracker.currentStep = VERIFYING
        txBuilder.verify(serviceHub)

        progressTracker.currentStep = SIGNING
        val ptx = serviceHub.signInitialTransaction(txBuilder)

        val sessions = mutableListOf<FlowSession>()
        if (newOwnerInfo.host != ourIdentity) {
            sessions += initiateFlow(newOwnerInfo.host)
        }

        val stx =
            if (sessions.isNotEmpty()) {
                progressTracker.currentStep = COLLECTING
                subFlow(CollectSignaturesFlow(ptx, sessions))
            } else {
                ptx
            }

        progressTracker.currentStep = FINALISING
        return subFlow(FinalityFlow(stx, sessions))
    }
}

@InitiatedBy(TransferFungibleTokenFlow::class)
class TransferFungibleTokenResponderFlow(
    private val counterpartySession: FlowSession,
) : FlowLogic<SignedTransaction>() {
    @Suspendable
    override fun call(): SignedTransaction {
        val signFlow =
            object : SignTransactionFlow(counterpartySession) {
                override fun checkTransaction(stx: SignedTransaction) { // Basic checks could be added
                }
            }
        val txId = subFlow(signFlow).id
        return subFlow(ReceiveFinalityFlow(counterpartySession, expectedTxId = txId))
    }
}
