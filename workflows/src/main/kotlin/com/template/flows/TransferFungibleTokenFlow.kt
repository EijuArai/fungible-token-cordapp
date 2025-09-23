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
import java.math.BigDecimal

/**
 * Transfers ownership of an existing FungibleToken from one account to another.
 * Selection is based on the (symbol, currentOwner, issuer) tuple.
 * After transfer, issuer remains unchanged, owner changes to newOwner.
 * Supports partial transfers - if the transfer amount is less than the available balance,
 * change will be returned to the current owner.
 * Assumptions: flow initiated by currentOwner's host node; both accounts are visible to that node.
 */
@StartableByRPC
@InitiatingFlow
class TransferFungibleTokenFlow(
    private val symbol: String,
    private val currentOwner: String,
    private val newOwner: String,
    private val issuer: String,
    private val amount: BigDecimal,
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

        // Validate amount parameter
        if (amount <= BigDecimal.ZERO) {
            throw FlowException("Transfer amount must be positive")
        }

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

        // Query all matching token states and calculate total available balance
        val criteria = QueryCriteria.VaultQueryCriteria(status = Vault.StateStatus.UNCONSUMED)
        val candidates =
            serviceHub.vaultService
                .queryBy(FungibleToken::class.java, criteria)
                .states
                .filter { it.state.data.symbol == symbol && it.state.data.owner == currentOwnerInfo && it.state.data.issuer == issuerInfo }

        if (candidates.isEmpty()) throw FlowException("No matching token state found to transfer")

        // Calculate total available balance
        val totalBalance = candidates.sumOf { it.state.data.amount }
        if (amount > totalBalance) {
            throw FlowException("Insufficient balance. Requested: $amount, Available: $totalBalance")
        }

        // Select tokens to consume (could be optimized with better selection strategy)
        val inputStates = mutableListOf<net.corda.core.contracts.StateAndRef<FungibleToken>>()
        var remainingAmount = amount

        for (candidate in candidates.sortedByDescending { it.state.data.amount }) {
            if (remainingAmount <= BigDecimal.ZERO) break
            inputStates.add(candidate)
            remainingAmount -= candidate.state.data.amount
        }

        progressTracker.currentStep = BUILDING
        val notary = inputStates.first().state.notary
        val txBuilder = TransactionBuilder(notary)

        // Add all input states
        inputStates.forEach { txBuilder.addInputState(it) }

        // Create transfer output
        val transferOutput =
            FungibleToken(
                symbol = symbol,
                amount = amount,
                owner = newOwnerInfo,
                issuer = issuerInfo,
                tag =
                    inputStates
                        .first()
                        .state.data.tag,
                participants = listOf(currentOwnerInfo.host, newOwnerInfo.host),
            )
        txBuilder.addOutputState(transferOutput, FungibleTokenContract.ID)

        // Calculate change amount
        val totalInputAmount = inputStates.sumOf { it.state.data.amount }
        val changeAmount = totalInputAmount - amount

        // Create change output if needed
        if (changeAmount > BigDecimal.ZERO) {
            val changeOutput =
                FungibleToken(
                    symbol = symbol,
                    amount = changeAmount,
                    owner = currentOwnerInfo,
                    issuer = issuerInfo,
                    tag =
                        inputStates
                            .first()
                            .state.data.tag,
                    participants = listOf(currentOwnerInfo.host),
                )
            txBuilder.addOutputState(changeOutput, FungibleTokenContract.ID)
        }

        val requiredSigners =
            listOf(currentOwnerInfo.host.owningKey, newOwnerInfo.host.owningKey).distinct()
        val command = Command(FungibleTokenContract.Commands.Transfer(), requiredSigners)
        txBuilder.addCommand(command)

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
