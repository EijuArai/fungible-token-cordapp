<p align="center">
  <img src="https://www.corda.net/wp-content/uploads/2016/11/fg005_corda_b.png" alt="Corda" width="500">
</p>

# Fungible Token CorDapp (Accounts-Based) - Kotlin

This CorDapp demonstrates a minimal account-based fungible token model on Corda using:

- IssueFungibleTokenFlow
- TransferFungibleTokenFlow
- RedeemFungibleTokenFlow
- QueryFungibleTokenBalanceFlow

It uses the Corda Accounts library (accounts-workflows / accounts-contracts) so all token
ownership & issuance is at the
account (AccountInfo) level rather than directly at the node Party level.

## Key Concepts

- One on-ledger FungibleToken state represents a single balance for the tuple (issuer account, owner
  account, symbol,
  tag).
- There is NO built‑in splitting/merging; transfers move the whole state. (Enhancements would be
  needed for partial
  transfer / UTXO style fragmentation.)
- Redeem marks the state as terminal by transferring ownership back to issuer and appending '
  |REDEEMED' to its tag (
  still an output per current contract shape).
- Balances are computed by aggregating all UNCONSUMED states per (owner, symbol); in the current
  model you typically
  have at most one live state per (issuer, owner, symbol) unless deliberately created otherwise.

## Prerequisites

- JDK 17
- Gradle wrapper (included)
- Bash / *nix shell (for examples)

## Build & Bootstrap Network

```bash
./gradlew clean deployNodes
./build/nodes/runnodes
```

This starts: Notary, PartyA, PartyB.

## Working With Accounts

The flows require accounts. Use the standard accounts library flows from a node shell.

Create accounts on PartyA:

```bash
start CreateAccount name: "IssuerA"
start CreateAccount name: "Alice"
```

Create accounts on PartyB:

```bash
start CreateAccount name: "Bob"
```

(Optional) Share account infos with counterparties if they need to reference them (e.g., to receive
transfers) – only
needed if remote node must resolve account info not already visible:

```bash
# From PartyA share Alice to PartyB
start ShareAccountInfoFlow accountName: "Alice", recipients: ["O=PartyB,L=New York,C=US"]
# From PartyA share IssuerA to PartyB (only if needed)
start ShareAccountInfoFlow accountName: "IssuerA", recipients: ["O=PartyB,L=New York,C=US"]
# From PartyB share Bob to PartyA
start ShareAccountInfoFlow accountName: "Bob", recipients: ["O=PartyA,L=London,C=GB"]
```

## 1. Issue Tokens

Flow: IssueFungibleTokenFlow

Parameters:

- owner: Account name that will own the issued tokens (must exist locally on issuer host because
  contract logic expects
  issuer & owner host to sign; owner account must be on the same node as issuer account in current
  implementation
  logic).
- issuer: Account name performing issuance (must be hosted on initiating node).
- symbol: Token symbol (e.g., "GOLD", "USD").
- amount: Positive BigDecimal.
- tag: Arbitrary metadata string (categorisation/version/label).

Example (PartyA shell):

```bash
start IssueFungibleTokenFlow owner: "Alice", issuer: "IssuerA", symbol: "GOLD", amount: 1000.00, tag: "batch-1"
```

Result: A new FungibleToken state with amount=1000.00 owned by Alice, issued by IssuerA.

## 2. Query Balances

Flow: QueryFungibleTokenBalanceFlow

Parameters:

- ownerAccount: Account name to query.
- symbol (optional): If provided, restrict aggregation to that symbol.

Examples:

```bash
# Single symbol
start QueryFungibleTokenBalanceFlow ownerAccount: "Alice", symbol: "GOLD"
```

Return: List of (symbol, amount) pairs (empty list if none).

## 3. Transfer Tokens

Flow: TransferFungibleTokenFlow

Transfers the entire FungibleToken state from currentOwnerAccount to newOwnerAccount (same symbol,
same issuer). Partial
transfers are NOT supported in this minimal model.

Parameters:

- symbol: Token symbol of the state to move.
- currentOwnerAccount: Present owner account name.
- newOwnerAccount: Destination owner account name.
- issuerAccount: Issuer account name (must match the state’s issuer and be local to initiating
  node).

Preconditions:

- Exactly one unconsumed FungibleToken must exist matching (symbol, currentOwnerAccount,
  issuerAccount) or the flow
  fails (ambiguous / not found).

Example (PartyA initiates if issuer host is PartyA and Alice -> Bob):

```bash
# First ensure PartyA knows Bob's account (shared) and PartyB knows IssuerA if needed.
start TransferFungibleTokenFlow symbol: "GOLD", currentOwner: "Alice", newOwner: "Bob", issuer: "IssuerA"
```

If newOwnerAccount is hosted on another node (e.g., Bob on PartyB), the flow collects that host’s
signature and both
hosts become participants of the new output state.

Re-check balances:

```bash
start QueryFungibleTokenBalanceFlow ownerAccount: "Alice", symbol: "GOLD"
start QueryFungibleTokenBalanceFlow ownerAccount: "Bob", symbol: "GOLD"
```

## 4. Redeem Tokens

Flow: RedeemFungibleTokenFlow

Retires a live token state (symbol, ownerAccount, issuerAccount). The flow:

1. Consumes the existing state.
2. Produces a new state with owner=issuer (host only), tag appended with "|REDEEMED" (idempotent if
   already contains
   that substring).

Parameters:

- symbol
- ownerAccount (current owner)
- issuerAccount (must be on initiator node)

Example (redeem Bob’s GOLD back to issuer if Bob currently owns it):

```bash
# Initiated from issuer host (PartyA) even if owner was on PartyB
start RedeemFungibleTokenFlow symbol: "GOLD", owner: "Bob", issuer: "IssuerA"
```

Post‑redeem, queries for Bob will show no live GOLD (unless other states exist); issuer will have a
terminal REDEEMED
state for audit.

## Typical End‑to‑End Session

1. Create accounts (IssuerA, Alice on PartyA; Bob on PartyB) & share.
2. Issue: IssueFungibleTokenFlow owner: "Alice" issuer: "IssuerA" symbol: "GOLD" amount: 500.00
   tag: "issuance-2025Q3"
3. Transfer to Bob: TransferFungibleTokenFlow symbol: "GOLD" currentOwnerAccount: "Alice"
   newOwnerAccount: "Bob"
   issuerAccount: "IssuerA"
4. Bob balance: QueryFungibleTokenBalanceFlow ownerAccount: "Bob"
5. Redeem: RedeemFungibleTokenFlow symbol: "GOLD" ownerAccount: "Bob" issuerAccount: "IssuerA"
6. Bob balance (should be empty); issuer sees REDEEMED state if querying vault directly.

## Troubleshooting

- FlowException "Account 'X' not found": Ensure account created on correct node or shared.
- FlowException "No matching token state found": Issue step missing or already transferred/redeemed.
- FlowException "Multiple matching token states found": You created more than one state for the
  same (symbol, owner,
  issuer); resolve manually or extend logic to aggregate/merge.
- Redeem does not reduce supply as expected: Remember the model emits a terminal state (still an
  output) for audit;
  treat states with tag containing REDEEMED as retired.

## Extending

Potential improvements:

- Add partial transfers / split & merge logic.
- Introduce linear IDs to better manage multiple balances per tuple.
- Enforce uniqueness at contract level (e.g., via reference state or external uniqueness service).
- Add issuer / symbol filters to QueryFungibleTokenBalanceFlow.

## Project Layout

- contracts/: FungibleToken state & contract.
- workflows/: Issuance, transfer, redeem, balance query flows.
- clients/: (If present) auxiliary client / web code.

## Testing

```bash
./gradlew test
```

## Disclaimer

This is a simplified educational example. It omits production features such as robust supply
tracking, partial amounts
handling, reference data, and advanced contract constraints.
