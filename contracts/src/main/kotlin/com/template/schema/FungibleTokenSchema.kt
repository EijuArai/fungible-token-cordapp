package com.template.schema

import net.corda.core.schemas.MappedSchema
import net.corda.core.schemas.PersistentState
import java.math.BigDecimal
import javax.persistence.Column
import javax.persistence.Entity
import javax.persistence.Table

object FungibleTokenSchema

object FungibleTokenSchemaV1 :
    MappedSchema(
        FungibleTokenSchema::class.java,
        1,
        listOf(PersistentFungibleToken::class.java),
    ) {
    override val migrationResource: String
        get() = "fungible-token-v1.changelog-master"

    @Entity
    @Table(name = "fungible_token")
    class PersistentFungibleToken : PersistentState {
        @Column(name = "owner")
        val owner: String

        @Column(name = "issuer")
        val issuer: String

        @Column(name = "symbol")
        val symbol: String

        @Column(name = "amount")
        val amount: BigDecimal

        @Column(name = "tag")
        val tag: String

        constructor(
            owner: String,
            issuer: String,
            symbol: String,
            amount: BigDecimal,
            tag: String = "",
        ) {
            this.owner = owner
            this.issuer = issuer
            this.symbol = symbol
            this.amount = amount
            this.tag = tag
        }
    }
}
