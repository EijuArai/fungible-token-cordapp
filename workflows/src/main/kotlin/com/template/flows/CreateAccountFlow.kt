package com.template.flows

import co.paralleluniverse.fibers.Suspendable
import com.r3.corda.lib.accounts.contracts.states.AccountInfo
import com.r3.corda.lib.accounts.workflows.services.KeyManagementBackedAccountService
import net.corda.core.contracts.StateAndRef
import net.corda.core.flows.FlowException
import net.corda.core.flows.FlowLogic
import net.corda.core.flows.StartableByRPC
import net.corda.core.utilities.ProgressTracker
import net.corda.core.utilities.getOrThrow

/**
 * Creates a new account on the local node.
 *
 * Parameters:
 *  - accountName: Name of the account to create (must be unique on this node).
 */
@StartableByRPC
class CreateAccountFlow(
    private val accountName: String,
) : FlowLogic<StateAndRef<AccountInfo>>() {
    companion object {
        object CREATING : ProgressTracker.Step("Creating account")

        object VERIFYING : ProgressTracker.Step("Verifying account creation")

        fun tracker() = ProgressTracker(CREATING, VERIFYING)
    }

    override val progressTracker: ProgressTracker = tracker()

    @Suspendable
    override fun call(): StateAndRef<AccountInfo> {
        progressTracker.currentStep = CREATING

        // Validate account name
        if (accountName.isBlank()) {
            throw FlowException("Account name cannot be blank")
        }

        val accountService = serviceHub.cordaService(KeyManagementBackedAccountService::class.java)

        // Check if account already exists
        val existingAccount = accountService.accountInfo(accountName).singleOrNull()
        if (existingAccount != null) {
            throw FlowException("Account with name '$accountName' already exists")
        }

        progressTracker.currentStep = VERIFYING

        // Create the account
        val newAccount = accountService.createAccount(accountName).getOrThrow()

        return newAccount
    }
}
