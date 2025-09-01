package com.template.flows

import co.paralleluniverse.fibers.Suspendable
import com.r3.corda.lib.accounts.workflows.services.KeyManagementBackedAccountService
import com.template.contracts.FungibleTokenContract
import com.template.states.FungibleToken
import net.corda.core.contracts.Command
import net.corda.core.flows.FinalityFlow
import net.corda.core.flows.FlowException
import net.corda.core.flows.FlowLogic
import net.corda.core.flows.InitiatingFlow
import net.corda.core.flows.StartableByRPC
import net.corda.core.identity.CordaX500Name
import net.corda.core.transactions.SignedTransaction
import net.corda.core.transactions.TransactionBuilder
import net.corda.core.utilities.ProgressTracker
import java.math.BigDecimal

/**
 * Issues a new FungibleToken. According to the contract the issuer and owner must be the same account.
 * Parameters:
 *  - owner: Name of the local account that will both receive and own the tokens.
 *  - issuer: Name of the local account that will both issue and own the tokens.
 *  - symbol: Ticker / symbol of the token (e.g. GOLD, USD).
 *  - amount: Positive BigDecimal amount to issue.
 *  - tag: Arbitrary tag / category metadata.
 */
@StartableByRPC
@InitiatingFlow
class IssueFungibleTokenFlow(
    private val owner: String,
    private val issuer: String,
    private val symbol: String,
    private val amount: BigDecimal,
    private val tag: String,
) : FlowLogic<SignedTransaction>() {
    companion object {
        object RETRIEVING : ProgressTracker.Step("Retrieving account information")

        object BUILDING : ProgressTracker.Step("Building transaction")

        object VERIFYING : ProgressTracker.Step("Verifying transaction")

        object SIGNING : ProgressTracker.Step("Signing transaction")

        object FINALISING : ProgressTracker.Step("Finalising transaction")

        fun tracker() = ProgressTracker(RETRIEVING, BUILDING, VERIFYING, SIGNING, FINALISING)
    }

    override val progressTracker: ProgressTracker = tracker()

    @Suspendable
    override fun call(): SignedTransaction {
        require(amount.signum() > 0) { "Amount must be positive" }

        progressTracker.currentStep = RETRIEVING
        val accountService = serviceHub.cordaService(KeyManagementBackedAccountService::class.java)
        val ownerStateAndRef =
            accountService.accountInfo(owner).singleOrNull()
                ?: throw FlowException("Account with name '$owner' not found")
        val ownerInfo = ownerStateAndRef.state.data
        if (ownerInfo.host != ourIdentity) {
            throw FlowException("Account '$owner' is not hosted on this node; issuer must be local")
        }

        val issuerStateAndRef =
            accountService.accountInfo(this.issuer).singleOrNull()
                ?: throw FlowException("Account with name '${this.issuer}' not found")
        val issuerInfo = issuerStateAndRef.state.data
        if (issuerInfo.host != ourIdentity) {
            throw FlowException("Account '${this.issuer}' is not hosted on this node; issuer must be local")
        }

        progressTracker.currentStep = BUILDING
        val notary =
            serviceHub.networkMapCache.getNotary(CordaX500Name.parse("O=Notary,L=London,C=GB"))
                ?: throw FlowException("Notary not found")

        val tokenState =
            FungibleToken(
                owner = ownerInfo,
                issuer = issuerInfo,
                symbol = symbol,
                amount = amount,
                tag = tag,
                participants = listOf(ourIdentity),
            )

        val command = Command(FungibleTokenContract.Commands.Issue(), ourIdentity.owningKey)
        val txBuilder =
            TransactionBuilder(notary)
                .addOutputState(tokenState, FungibleTokenContract.ID)
                .addCommand(command)

        progressTracker.currentStep = VERIFYING
        txBuilder.verify(serviceHub)

        progressTracker.currentStep = SIGNING
        val ptx = serviceHub.signInitialTransaction(txBuilder)

        progressTracker.currentStep = FINALISING
        return subFlow(FinalityFlow(ptx, emptyList()))
    }
}
