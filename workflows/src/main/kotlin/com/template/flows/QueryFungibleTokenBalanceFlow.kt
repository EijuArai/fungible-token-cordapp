package com.template.flows

import co.paralleluniverse.fibers.Suspendable
import com.r3.corda.lib.accounts.workflows.services.KeyManagementBackedAccountService
import com.template.states.FungibleToken
import net.corda.core.flows.FlowException
import net.corda.core.flows.FlowLogic
import net.corda.core.flows.StartableByRPC
import net.corda.core.node.services.Vault
import net.corda.core.node.services.vault.QueryCriteria
import net.corda.core.serialization.CordaSerializable
import java.math.BigDecimal

/**
 * Returns the fungible token balance(s) for a given owner account visible to this node.
 * If [symbol] is provided, only that symbol's balance is returned (at most one entry).
 * Otherwise, all unconsumed FungibleToken states for the owner are aggregated per symbol.
 *
 * @param ownerAccount Name of the owner account whose balances to query.
 * @param symbol Optional token symbol filter.
 */
@StartableByRPC
class QueryFungibleTokenBalanceFlow(
    private val ownerAccount: String,
    private val symbol: String,
) : FlowLogic<QueryFungibleTokenBalanceFlow.FungibleTokenBalance>() {
    @CordaSerializable
    data class FungibleTokenBalance(
        val symbol: String,
        val amount: BigDecimal,
    )

    @Suspendable
    override fun call(): FungibleTokenBalance {
        val accountService = serviceHub.cordaService(KeyManagementBackedAccountService::class.java)
        val ownerInfo =
            accountService
                .accountInfo(ownerAccount)
                .singleOrNull()
                ?.state
                ?.data
                ?: throw FlowException("Account '$ownerAccount' not found")

        val criteria = QueryCriteria.VaultQueryCriteria(status = Vault.StateStatus.UNCONSUMED)
        val states =
            serviceHub.vaultService
                .queryBy(FungibleToken::class.java, criteria)
                .states
                .filter { it.state.data.owner == ownerInfo && it.state.data.symbol == symbol }

        val totalAmount = states.fold(BigDecimal.ZERO) { acc, sref -> acc + sref.state.data.amount }

        return FungibleTokenBalance(symbol, totalAmount)
    }
}
