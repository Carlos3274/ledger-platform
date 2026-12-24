# Spec 002: Account balance and statement

- Status: Draft
- Related: ADR-0003 (stored balance + pessimistic locking), spec 001 (transfer), ADR-0005 (error format)

## Goal

Let a client see an account's current balance and page through its history (newest first), quickly on every page and without ever skipping or repeating an entry.

## API

### `GET /accounts/{id}` (changed, additive)

Adds `balance` to the existing response:
```json
{ "id": "uuid", "name": "Alice", "currency": "BRL", "balance": 1050, "createdAt": "..." }
```
`balance` is in the currency's minor unit, like every amount in the API.

### `GET /accounts/{id}/entries?limit=50&cursor=...` (new)

Response `200 OK`:
```json
{
  "accountId": "uuid",
  "currency": "BRL",
  "items": [
    {
      "entryId": "uuid",
      "transferId": "uuid",
      "amount": -300,
      "balanceAfter": 700,
      "counterpartyAccountId": "uuid",
      "createdAt": "2026-12-18T22:30:00Z"
    }
  ],
  "nextCursor": "opaque-string-or-null"
}
```
- Newest first (descending `seq`).
- `amount` is signed: negative = debit, positive = credit.
- `counterpartyAccountId`: the other account of the transfer (`to_account_id` for a debit, `from_account_id` for a credit).
- `nextCursor` is `null` on the last page. Clients must treat it as opaque.
- An account with no entries returns `items: []` and `nextCursor: null`.

## Data model (migration V3)

- `entries.seq BIGINT GENERATED ALWAYS AS IDENTITY`, `NOT NULL`, unique.
- `entries.balance_after BIGINT NOT NULL`: the account's balance right after this entry.
- Index on `(account_id, seq)`.
- Existing rows are backfilled: they get a `seq` (any order is acceptable, since only dev/test data exists) and a `balance_after` computed cumulatively in `seq` order per account, so I4 holds right after the migration.
- V1 and V2 are not edited.

## Business rules

1. **Ordering key is `seq`, never `created_at`.** `now()` is the transaction start time, and lock waits can invert it.
2. **`seq` is monotonic per account only because entries are inserted while holding the account's row lock (ADR-0003).** This dependency must be stated in a code comment next to the query and in CLAUDE.md. Removing the lock breaks the statement ordering as well as the balance.
3. **`balance_after` is written by the transfer, inside the same transaction, under the lock.** It's the same value written to `accounts.balance`. It is never computed at read time.
4. **Pagination is keyset:**
   - First page: `WHERE account_id = :id ORDER BY seq DESC LIMIT :limit + 1`
   - Next pages: `... AND seq < :cursorSeq ...`
   - If `limit + 1` rows come back, return `limit` rows and set `nextCursor` from the last returned row.
   - No `OFFSET`, no `COUNT(*)`.
5. **Cursor:** base64url encoding of `seq`, with no meaning promised to clients.
6. **Reads take no locks:** plain `SELECT` only (MVCC). No transaction is required.
7. **`limit`:** default 50, range 1-200.

## Error cases (Problem Details, RFC 9457)

| Case | Status |
|---|---|
| Account not found (both endpoints) | 404 |
| `limit` outside 1-200 or not a number | 400 |
| `cursor` that doesn't decode to a positive number | 400 |
| Invalid UUID in the path | 400 |

The empty-body 404 on `GET /accounts/{id}` becomes a Problem Details 404, so the whole API uses one error format. This decision is recorded in ADR-0005.

## Invariants

- I1-I3 from spec 001 still hold.
- **I4:** for each account, ordered by `seq`: `balance_after(n) = balance_after(n-1) + amount(n)` (with `balance_after(0) = 0`), and the latest `balance_after` equals `accounts.balance`.
- I4 is added to the shared SQL invariant check that runs after every test.

## Mandatory tests (Testcontainers, `postgres:18`)

| Test | Proof it can fail (mutation check) |
|---|---|
| Balance is returned by `GET /accounts/{id}` after transfers | Return a hardcoded 0 → red |
| Paging through 120 entries with `limit=50` returns 50, 50, 20; every entry exactly once, in descending `seq`; last `nextCursor` is null | Take the cursor from the extra row instead of the last returned row → a skipped entry → red. (`OFFSET` returns correct pages while the data does not change, so only the next test can catch it) |
| **New entries arriving while paging** don't cause duplicates or misses in the pages already requested | Replace keyset with `OFFSET` → duplicates → red |
| `balanceAfter` and `counterpartyAccountId` are correct for debit and credit | Swap the counterparty columns → red |
| I4 holds after the concurrency tests from spec 001 | Write `balance_after` from the balance read *before* the lock → red under concurrency |
| Errors: unknown account, bad limit, bad cursor → 404/400 Problem Details | Remove one validation → red |
| Empty account → `items: []`, `nextCursor: null` | Always return a cursor → red |

## Decisions on open points

- **Cursor format:** the decimal text of `seq` in base64url without padding. Any other spelling of the same number (`007`, `+5`, padding) is a 400.
- **Error precedence:** bad parameters (400) are reported before an unknown account (404).
- **Empty parameters:** `?cursor=` is a 400; `?limit=` uses the default of 50.
- **Foreign or past-the-end cursor:** a valid cursor is not checked against the account. The answer is a 200 with the account's entries below that `seq`.
- **`POST /accounts`** also returns `balance` (always 0), because it shares the account response.
- **Funding entries** show the system account id as the counterparty.
- **Backfill guard:** V3 fails if an account's latest `balance_after` differs from its balance. The backfill has no automated test; it is checked by hand.

## Out of scope

Filtering by date or type, jumping to a page number, total count, CSV export, authentication (known gap: anyone with an account id can read its statement), running balance per currency (one currency per account).

## Done criteria

- `./mvnw verify` is green locally and in CI.
- Each mandatory test has been seen red by its mutation check, and the result is recorded in the PR (template).
- ADR-0005 (Problem Details for all endpoints) is merged.
- CLAUDE.md states that statement ordering depends on the account lock.
- No changes to files the plan didn't list.
