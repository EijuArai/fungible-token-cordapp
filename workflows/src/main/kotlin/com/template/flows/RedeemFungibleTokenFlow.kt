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
 * Redeems (retires) an existing FungibleToken. For compatibility with the current contract which
 * requires a (single) output on Redeem, we emit a terminal token state whose owner is set back to the issuer
 * and whose tag is annotated with REDEEMED. Applications can treat this terminal state as retired.
 * Supports partial redemption - if the redemption amount is less than the available balance,
 * change will be returned to the owner.
 *
 * Parameters:
 *  - symbol: token symbol to redeem.
 *  - owner: current owner's account name.
 *  - issuer: issuer account name (must be local host to authorise redemption).
 *  - amount: amount to redeem (must be positive).
 */
@StartableByRPC
@InitiatingFlow
class RedeemFungibleTokenFlow(
    private val symbol: String,
    private val owner: String,
    private val issuer: String,
    private val amount: BigDecimal,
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

        // Validate amount parameter
        if (amount <= BigDecimal.ZERO) {
            throw FlowException("Redeem amount must be positive")
        }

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

        // Query all matching token states and calculate total available balance
        val criteria = QueryCriteria.VaultQueryCriteria(status = Vault.StateStatus.UNCONSUMED)
        val candidates =
            serviceHub.vaultService
                .queryBy(FungibleToken::class.java, criteria)
                .states
                .filter { it.state.data.symbol == symbol && it.state.data.owner == ownerInfo && it.state.data.issuer == issuerInfo }

        if (candidates.isEmpty()) throw FlowException("No unconsumed token found for symbol=$symbol owner=$owner issuer=$issuer")

        // Calculate total available balance
        val totalBalance = candidates.sumOf { it.state.data.amount }
        if (amount > totalBalance) {
            throw FlowException("Insufficient balance. Requested: $amount, Available: $totalBalance")
        }

        // Select tokens to consume (largest first strategy)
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

        // Calculate change amount
        val totalInputAmount = inputStates.sumOf { it.state.data.amount }
        val changeAmount = totalInputAmount - amount

        // Create change output if needed
        if (changeAmount > BigDecimal.ZERO) {
            val changeOutput =
                FungibleToken(
                    symbol = symbol,
                    amount = changeAmount,
                    owner = ownerInfo,
                    issuer = issuerInfo,
                    tag =
                        inputStates
                            .first()
                            .state.data.tag,
                    // keep original tag for change
                    participants = listOf(ownerInfo.host),
                )
            txBuilder.addOutputState(changeOutput, FungibleTokenContract.ID)
        }

        val commandSigners = listOf(issuerInfo.host.owningKey)
        val command = Command(FungibleTokenContract.Commands.Redeem(), commandSigners)
        txBuilder.addCommand(command)

        progressTracker.currentStep = VERIFYING
        txBuilder.verify(serviceHub)

        progressTracker.currentStep = SIGNING
        val ptx = serviceHub.signInitialTransaction(txBuilder)

        // Collect signatures from owner host if different and was a participant
        val sessions = mutableListOf<FlowSession>()
        if (inputStates.any {
                it.state.data.participants
                    .map { p -> p.owningKey }
                    .contains(ownerInfo.host.owningKey)
            } &&
            ownerInfo.host != ourIdentity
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
