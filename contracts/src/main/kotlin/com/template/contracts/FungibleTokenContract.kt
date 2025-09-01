package com.template.contracts

import com.template.states.FungibleToken
import net.corda.core.contracts.CommandData
import net.corda.core.contracts.CommandWithParties
import net.corda.core.contracts.Contract
import net.corda.core.contracts.requireThat
import net.corda.core.transactions.LedgerTransaction
import java.util.stream.Collectors

class FungibleTokenContract : Contract {
    override fun verify(tx: LedgerTransaction) {
        val commands: MutableList<CommandWithParties<CommandData>> =
            tx.commands
                .stream()
                .filter { e: CommandWithParties<CommandData> -> e.value is Commands }
                .collect(Collectors.toList())
        requireThat { "There should only be one command present.".using(commands.size < 2) }
        for (command in commands) {
            val commandData = command.value as Commands
            when (commandData) {
                is Commands.Issue -> {
                    requireThat { "No inputs should be present when issuing.".using(tx.inputs.isEmpty()) }
                    requireThat { "Only one output states should be created when issuing.".using(tx.outputs.size == 1) }
                    requireThat { "No inputs should be present when issuing.".using(tx.inputs.isEmpty()) }
                    val out: FungibleToken = tx.outputsOfType<FungibleToken>().single()
                    requireThat { "The issuer must be a signer.".using(command.signers.contains(out.issuer.host.owningKey)) }
                    requireThat { "The value must be non-negative.".using(out.amount.signum() > 0) }
                }

                is Commands.Transfer -> {
                    requireThat { "There should be inputs when transfer.".using(!tx.inputs.isEmpty()) }
                    requireThat {
                        "Only one output states should be created when transfer.".using(
                            tx.outputs.size == 1,
                        )
                    }
                    val out: FungibleToken = tx.outputsOfType<FungibleToken>().single()
                    requireThat {
                        // Corrected logic: issuer and owner must differ after a transfer
                        "The issuer and the owner cannot be the same entity.".using(
                            out.owner != out.issuer,
                        )
                    }
                    requireThat {
                        "All of the participants must be signers.".using(
                            command.signers.containsAll(out.participants.map { it.owningKey }),
                        )
                    }
                }

                is Commands.Redeem -> {
                    requireThat { "There should be inputs when redeem.".using(!tx.inputs.isEmpty()) }
                    val out: FungibleToken = tx.outputsOfType<FungibleToken>().single()
                    requireThat {
                        "All of the participants must be signers.".using(
                            command.signers.containsAll(
                                out
                                    .participants
                                    .map { it.owningKey },
                            ),
                        )
                    }
                }
            }
        }
    }

    interface Commands : CommandData {
        class Issue : Commands

        class Transfer : Commands

        class Redeem : Commands
    }

    companion object {
        const val ID: String = "com.template.contracts.FungibleTokenContract"
    }
}
