package com.template.flows

import co.paralleluniverse.fibers.Suspendable
import com.r3.corda.lib.accounts.contracts.states.AccountInfo
import com.r3.corda.lib.accounts.workflows.accountService
import net.corda.core.contracts.StateAndRef
import net.corda.core.flows.FlowException
import net.corda.core.flows.FlowLogic
import net.corda.core.flows.InitiatingFlow
import net.corda.core.flows.StartableByRPC
import net.corda.core.identity.Party
import net.corda.core.utilities.ProgressTracker
import net.corda.core.utilities.ProgressTracker.Step

/**
 * Shares the specified local AccountInfo with the provided list of parties.
 * Params:
 *  - accountName: String (name of the local account to share)
 *  - recipients: List<Party> (parties to receive the account info)
 * Returns the StateAndRef<AccountInfo> that was shared.
 */
@StartableByRPC
@InitiatingFlow
class ShareAccountInfoFlow(
    private val accountName: String,
    private val recipients: List<Party>,
) : FlowLogic<StateAndRef<AccountInfo>>() {
    companion object {
        object RETRIEVING : Step("Retrieving account info.")

        object SHARING : Step("Sharing account info with recipients.")

        object DONE : Step("Done.")

        fun tracker() = ProgressTracker(RETRIEVING, SHARING, DONE)
    }

    override val progressTracker: ProgressTracker = tracker()

    @Suspendable
    override fun call(): StateAndRef<AccountInfo> {
        if (recipients.isEmpty()) throw FlowException("Recipients list must not be empty.")

        progressTracker.currentStep = RETRIEVING
        val accountInfos = accountService.accountInfo(accountName)
        if (accountInfos.isEmpty()) throw FlowException("Account '$accountName' not found.")
        val accountInfo =
            accountInfos.singleOrNull()
                ?: throw FlowException("Multiple accounts named '$accountName' found; expected exactly one.")

        progressTracker.currentStep = SHARING
        val targets = recipients.filter { it != ourIdentity }.distinct()
        if (targets.isEmpty()) throw FlowException("No valid external recipients to share with (our identity was the only entry).")
        targets.forEach { party: Party ->
            accountService.shareAccountInfoWithParty(accountInfo.state.data.identifier.id, party)
        }

        progressTracker.currentStep = DONE
        return accountInfo
    }
}
