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
 * Redeems (retires) an existing FungibleToken. For compatibility with the current contract which
 * requires a (single) output on Redeem, we emit a terminal token state whose owner is set back to the issuer
 * and whose tag is annotated with REDEEMED. Applications can treat this terminal state as retired.
 *
 * Parameters:
 *  - symbol: token symbol to redeem.
 *  - ownerAccount: current owner's account name.
 *  - issuerAccount: issuer account name (must be local host to authorise redemption).
 */
@StartableByRPC
@InitiatingFlow
class RedeemFungibleTokenFlow(
    private val symbol: String,
    private val owner: String,
    private val issuer: String,
) : FlowLogic<SignedTransaction>() {
    companion object {
        object RETRIEVING : ProgressTracker.Step("Retrieving accounts and token")

        object BUILDING : ProgressTracker.Step("Building redeem transaction")

        object VERIFYING : ProgressTracker.Step("Verifying transaction")

        object SIGNING : ProgressTracker.Step("Signing transaction")

        object COLLECTING : ProgressTracker.Step("Collecting signatures")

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
        if (issuerInfo.host != ourIdentity) throw FlowException("Issuer account must be hosted on this node")
        val ownerInfo =
            accountService
                .accountInfo(owner)
                .singleOrNull()
                ?.state
                ?.data
                ?: throw FlowException("Owner account '$owner' not found")

        // Locate the token to redeem.
        val criteria = QueryCriteria.VaultQueryCriteria(status = Vault.StateStatus.UNCONSUMED)
        val matches =
            serviceHub.vaultService
                .queryBy(FungibleToken::class.java, criteria)
                .states
                .filter { it.state.data.symbol == symbol && it.state.data.owner == ownerInfo && it.state.data.issuer == issuerInfo }
        if (matches.isEmpty()) throw FlowException("No unconsumed token found for symbol=$symbol owner=$owner issuer=$issuer")
        if (matches.size > 1) throw FlowException("Multiple token states matched; redemption ambiguous")
        val input = matches.single()
        val inputState = input.state.data

        progressTracker.currentStep = BUILDING
        val notary = input.state.notary
        val redeemedTag =
            if (inputState.tag.contains("REDEEMED")) inputState.tag else inputState.tag + "|REDEEMED"
        val outputState =
            inputState.copy(
                owner = issuerInfo, // return ownership to issuer to mark retirement
                participants = listOf(issuerInfo.host),
                tag = redeemedTag,
            )

        val commandSigners = listOf(issuerInfo.host.owningKey)
        val command = Command(FungibleTokenContract.Commands.Redeem(), commandSigners)
        val txBuilder =
            TransactionBuilder(notary)
                .addInputState(input)
                .addOutputState(outputState, FungibleTokenContract.ID)
                .addCommand(command)

        progressTracker.currentStep = VERIFYING
        txBuilder.verify(serviceHub)

        progressTracker.currentStep = SIGNING
        val ptx = serviceHub.signInitialTransaction(txBuilder)

        // If the previous owner host differs and is a participant of input, collect signature (they were a participant).
        val sessions = mutableListOf<FlowSession>()
        if (inputState.participants
                .map { it.owningKey }
                .contains(ownerInfo.host.owningKey) && ownerInfo.host != ourIdentity
        ) {
            sessions += initiateFlow(ownerInfo.host)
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

@InitiatedBy(RedeemFungibleTokenFlow::class)
class RedeemFungibleTokenResponderFlow(
    private val counterpartySession: FlowSession,
) : FlowLogic<SignedTransaction>() {
    @Suspendable
    override fun call(): SignedTransaction {
        val signFlow =
            object : SignTransactionFlow(counterpartySession) {
                override fun checkTransaction(stx: SignedTransaction) { // Additional checks could be added
                }
            }
        val txId = subFlow(signFlow).id
        return subFlow(ReceiveFinalityFlow(counterpartySession, expectedTxId = txId))
    }
}
