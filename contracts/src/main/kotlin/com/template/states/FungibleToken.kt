package com.template.states

import com.r3.corda.lib.accounts.contracts.states.AccountInfo
import com.template.contracts.FungibleTokenContract
import com.template.schema.FungibleTokenSchemaV1
import net.corda.core.contracts.BelongsToContract
import net.corda.core.contracts.ContractState
import net.corda.core.identity.AbstractParty
import net.corda.core.schemas.MappedSchema
import net.corda.core.schemas.PersistentState
import net.corda.core.schemas.QueryableState
import org.web3j.abi.datatypes.DynamicStruct
import org.web3j.abi.datatypes.Utf8String
import org.web3j.abi.datatypes.generated.Uint256
import java.math.BigDecimal

@BelongsToContract(FungibleTokenContract::class)
data class FungibleToken(
    val owner: AccountInfo,
    val issuer: AccountInfo,
    val symbol: String,
    val amount: BigDecimal,
    val tag: String,
    override val participants: List<AbstractParty>,
) : ContractState,
    QueryableState {
    fun createAbiObject(): DynamicStruct =
        DynamicStruct(
            Utf8String(symbol),
            Uint256(amount.toBigInteger()),
            Utf8String(issuer.identifier.toString()),
            Utf8String(owner.identifier.toString()),
        )

    override fun generateMappedObject(schema: MappedSchema): PersistentState {
        if (schema is FungibleTokenSchemaV1) {
            return FungibleTokenSchemaV1.PersistentFungibleToken(
                this.owner.name.toString(),
                this.issuer.name.toString(),
                this.symbol,
                this.amount,
                this.tag,
            )
        } else {
            throw IllegalArgumentException("Unrecognised schema \$schema")
        }
    }

    override fun supportedSchemas(): Iterable<MappedSchema> = listOf(FungibleTokenSchemaV1)

    override fun toString(): String = "FungibleToken(issuer=$issuer, symbol='$symbol', amount=$amount, owner=$owner, tag=$tag)"

    fun isFungibleWith(other: FungibleToken): Boolean = other.issuer == issuer && other.symbol == symbol

    fun withNewOwner(newOwner: AccountInfo): FungibleToken = copy(owner = newOwner)
}
