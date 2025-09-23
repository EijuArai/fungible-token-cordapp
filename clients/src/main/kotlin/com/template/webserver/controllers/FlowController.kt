package com.template.webserver.controllers

import com.template.flows.CreateAccountFlow
import com.template.flows.IssueFungibleTokenFlow
import com.template.flows.QueryFungibleTokenBalanceFlow
import com.template.flows.RedeemFungibleTokenFlow
import com.template.flows.ShareAccountInfoFlow
import com.template.flows.TransferFungibleTokenFlow
import com.template.webserver.NodeRPCConnection
import net.corda.core.identity.CordaX500Name
import net.corda.core.messaging.startTrackedFlow
import net.corda.core.utilities.getOrThrow
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal

/**
 * Define your API endpoints here.
 */
@RestController
@RequestMapping("/") // The paths for HTTP requests are relative to this base path.
class FlowController(
    rpc: NodeRPCConnection,
) {
    companion object {
        private val logger = LoggerFactory.getLogger(RestController::class.java)
    }

    private val proxy = rpc.proxy

    data class IssueFungibleTokenRequest(
        val owner: String,
        val issuer: String,
        val symbol: String,
        val amount: BigDecimal,
        val tag: String,
    )

    data class TransferFungibleTokenRequest(
        val symbol: String,
        val currentOwner: String,
        val newOwner: String,
        val issuer: String,
        val amount: BigDecimal,
    )

    data class RedeemFungibleTokenRequest(
        val symbol: String,
        val owner: String,
        val issuer: String,
        val amount: BigDecimal,
    )

    data class QueryFungibleTokenBalanceRequest(
        val ownerAccount: String,
        val symbol: String,
    )

    data class ShareAccountInfoRequest(
        val accountName: String,
        val recipients: List<String>, // List of party names in X500 format
    )

    data class CreateAccountRequest(
        val accountName: String,
    )

    @GetMapping(value = ["/templateendpoint"], produces = ["text/plain"])
    private fun templateendpoint(): String = "Define an endpoint here."

    /**
     * Endpoint for creating new accounts
     * @param request The account details including account name
     * @return Account information or error details
     */
    @PostMapping(value = ["/create-account"])
    fun createAccount(
        @RequestBody request: CreateAccountRequest,
    ): ResponseEntity<Any> =
        try {
            logger.info("Creating account: ${request.accountName}")

            val accountInfo =
                proxy
                    .startTrackedFlow(
                        ::CreateAccountFlow,
                        request.accountName,
                    ).returnValue
                    .getOrThrow()

            logger.info("Account created successfully. Account ID: ${accountInfo.state.data.identifier}")

            ResponseEntity
                .status(HttpStatus.CREATED)
                .body(
                    mapOf(
                        "accountId" to
                            accountInfo.state.data.identifier
                                .toString(),
                        "accountName" to accountInfo.state.data.name,
                        "host" to accountInfo.state.data.host.name.organisation,
                        "message" to "Account created successfully",
                    ),
                )
        } catch (e: Exception) {
            logger.error("Failed to create account: ${e.message}", e)
            ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(mapOf("error" to (e.message ?: "Unknown error occurred")))
        }

    /**
     * Endpoint for issuing new fungible tokens
     * @param request The token details including owner, issuer, symbol, amount and tag
     * @return Transaction ID of the issued tokens or error details
     */
    @PostMapping(value = ["/issue-token"])
    fun issueToken(
        @RequestBody request: IssueFungibleTokenRequest,
    ): ResponseEntity<Any> =
        try {
            logger.info("Issuing token: ${request.symbol} amount: ${request.amount} for owner: ${request.owner}")

            val signedTx =
                proxy
                    .startTrackedFlow(
                        ::IssueFungibleTokenFlow,
                        request.owner,
                        request.issuer,
                        request.symbol,
                        request.amount,
                        request.tag,
                    ).returnValue
                    .getOrThrow()

            logger.info("Token issued successfully. Transaction ID: ${signedTx.id}")

            ResponseEntity
                .status(HttpStatus.CREATED)
                .body(
                    mapOf(
                        "transactionId" to signedTx.id.toString(),
                        "message" to "Token issued successfully",
                        "symbol" to request.symbol,
                        "amount" to request.amount,
                        "owner" to request.owner,
                    ),
                )
        } catch (e: Exception) {
            logger.error("Failed to issue token: ${e.message}", e)
            ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(mapOf("error" to (e.message ?: "Unknown error occurred")))
        }

    /**
     * Endpoint for transferring fungible tokens between accounts
     * @param request The transfer details including symbol, current owner, new owner, and issuer
     * @param request The transfer details including symbol, current owner, new owner, issuer, and amount
     */
    @PostMapping(value = ["/transfer-token"])
    fun transferToken(
        @RequestBody request: TransferFungibleTokenRequest,
    ): ResponseEntity<Any> =
        try {
            logger.info("Transferring token: ${request.symbol} from ${request.currentOwner} to ${request.newOwner}")
            logger.info(
                "Transferring token: ${request.symbol} amount: ${request.amount} from ${request.currentOwner} to ${request.newOwner}",
            )
            val signedTx =
                proxy
                    .startTrackedFlow(
                        ::TransferFungibleTokenFlow,
                        request.symbol,
                        request.currentOwner,
                        request.newOwner,
                        request.issuer,
                        request.amount,
                    ).returnValue
                    .getOrThrow()

            logger.info("Token transferred successfully. Transaction ID: ${signedTx.id}")

            ResponseEntity
                .status(HttpStatus.OK)
                .body(
                    mapOf(
                        "transactionId" to signedTx.id.toString(),
                        "message" to "Token transferred successfully",
                        "symbol" to request.symbol,
                        "currentOwner" to request.currentOwner,
                        "amount" to request.amount,
                        "newOwner" to request.newOwner,
                        "issuer" to request.issuer,
                    ),
                )
        } catch (e: Exception) {
            logger.error("Failed to transfer token: ${e.message}", e)
            ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(mapOf("error" to (e.message ?: "Unknown error occurred")))
        }

    /**
     * Endpoint for redeeming (retiring) fungible tokens
     * @param request The redeem details including symbol, owner, and issuer
     * @param request The redeem details including symbol, owner, issuer, and amount
     */
    @PostMapping(value = ["/redeem-token"])
    fun redeemToken(
        @RequestBody request: RedeemFungibleTokenRequest,
    ): ResponseEntity<Any> =
        try {
            logger.info("Redeeming token: ${request.symbol} for owner: ${request.owner}")
            logger.info("Redeeming token: ${request.symbol} amount: ${request.amount} for owner: ${request.owner}")
            val signedTx =
                proxy
                    .startTrackedFlow(
                        ::RedeemFungibleTokenFlow,
                        request.symbol,
                        request.owner,
                        request.issuer,
                        request.amount,
                    ).returnValue
                    .getOrThrow()

            logger.info("Token redeemed successfully. Transaction ID: ${signedTx.id}")

            ResponseEntity
                .status(HttpStatus.OK)
                .body(
                    mapOf(
                        "transactionId" to signedTx.id.toString(),
                        "message" to "Token redeemed successfully",
                        "symbol" to request.symbol,
                        "owner" to request.owner,
                        "amount" to request.amount,
                        "issuer" to request.issuer,
                    ),
                )
        } catch (e: Exception) {
            logger.error("Failed to redeem token: ${e.message}", e)
            ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(mapOf("error" to (e.message ?: "Unknown error occurred")))
        }

    /**
     * Endpoint for querying fungible token balance
     * @param request The query details including owner account and symbol
     * @return Token balance information or error details
     */
    @PostMapping(value = ["/query-balance"])
    fun queryBalance(
        @RequestBody request: QueryFungibleTokenBalanceRequest,
    ): ResponseEntity<Any> =
        try {
            logger.info("Querying balance for symbol: ${request.symbol} and owner: ${request.ownerAccount}")

            val balance =
                proxy
                    .startTrackedFlow(
                        ::QueryFungibleTokenBalanceFlow,
                        request.ownerAccount,
                        request.symbol,
                    ).returnValue
                    .getOrThrow()

            logger.info("Balance query successful. Symbol: ${balance.symbol}, Amount: ${balance.amount}")

            ResponseEntity
                .status(HttpStatus.OK)
                .body(
                    mapOf(
                        "symbol" to balance.symbol,
                        "amount" to balance.amount,
                        "ownerAccount" to request.ownerAccount,
                        "message" to "Balance retrieved successfully",
                    ),
                )
        } catch (e: Exception) {
            logger.error("Failed to query balance: ${e.message}", e)
            ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(mapOf("error" to (e.message ?: "Unknown error occurred")))
        }

    /**
     * Endpoint for sharing account information with other parties
     * @param request The share details including account name and recipient party names
     * @return Account information that was shared or error details
     */
    @PostMapping(value = ["/share-account"])
    fun shareAccountInfo(
        @RequestBody request: ShareAccountInfoRequest,
    ): ResponseEntity<Any> =
        try {
            logger.info("Sharing account info for account: ${request.accountName} with recipients: ${request.recipients}")

            // Convert recipient names to Party objects
            val recipientParties =
                request.recipients.map { recipientName ->
                    val cordaX500Name = CordaX500Name.parse(recipientName)
                    proxy.wellKnownPartyFromX500Name(cordaX500Name)
                        ?: throw IllegalArgumentException("Party not found for name: $recipientName")
                }

            val accountInfo =
                proxy
                    .startTrackedFlow(
                        ::ShareAccountInfoFlow,
                        request.accountName,
                        recipientParties,
                    ).returnValue
                    .getOrThrow()

            logger.info("Account info shared successfully. Account ID: ${accountInfo.state.data}")

            ResponseEntity
                .status(HttpStatus.OK)
                .body(
                    mapOf(
                        "accountId" to
                            accountInfo.state.data.identifier
                                .toString(),
                        "accountName" to accountInfo.state.data.name,
                        "host" to accountInfo.state.data.host.name.organisation,
                        "recipients" to request.recipients,
                        "message" to "Account information shared successfully",
                    ),
                )
        } catch (e: Exception) {
            logger.error("Failed to share account info: ${e.message}", e)
            ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(mapOf("error" to (e.message ?: "Unknown error occurred")))
        }
}
