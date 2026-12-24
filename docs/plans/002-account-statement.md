# Plan: Spec 002 — account balance and statement

## Context
Spec 002 adds `balance` to `GET /accounts/{id}` and a new `GET /accounts/{id}/entries` that pages newest-first with a keyset cursor. It also brings the whole API onto one error format (RFC 9457 Problem Details, ADR-0005). Today:
- `entries` has no ordering key and no `balance_after`.
- `GET /accounts/{id}` returns an empty-body 404.
- Only `TransferController` returns Problem Details (`TransferExceptionHandler` is scoped to it).

Goal: implement the spec without weakening the ADR-0003 locking rules, and make every mandatory test go red under its mutation.

## Files

| File | Change |
|---|---|
| `src/main/resources/db/migration/V3__entries_seq_and_balance_after.sql` | **new**: migration + backfill |
| `account/Account.java` | add `long balance` (between `currency` and `createdAt`) |
| `account/AccountRepository.java` | `insert` RETURNING and `findById` SELECT include `balance` |
| `account/AccountController.java` | 404 → `throw new ResponseStatusException(NOT_FOUND, "Account not found")` |
| `statement/StatementController.java` | **new**: `GET /accounts/{id}/entries` |
| `statement/StatementRepository.java` | **new**: the two keyset queries + a private `Row` record (item + `seq`) |
| `statement/StatementResponse.java`, `statement/StatementItem.java` | **new**: response records |
| `statement/StatementCursor.java` | **new**: encode/decode |
| `transfer/TransferRepository.java` | `insertEntry(..., long balanceAfter)` |
| `transfer/TransferService.java` | compute new balances first, pass them to both `insertEntry` and `updateBalance`; class becomes `public` (its methods stay package-private, so `fund` is still unreachable from other packages) |
| `transfer/TransferRejectedException.java` | class, `Reason` and `reason()` become `public` |
| `transfer/TransferExceptionHandler.java` | **deleted**; replaced by ↓ |
| `web/ApiExceptionHandler.java` | **new**: application-wide `@RestControllerAdvice extends ResponseEntityExceptionHandler` |
| `CLAUDE.md` | rule: statement ordering (`seq`) depends on the account lock; `balance_after` written only with `updateBalance` |
| `docs/specs/002-account-statement.md` | fix "ADR-0005 (to be written)" → written; record answers to open questions |
| tests: see Tests section |

(All Java paths are under `src/main/java/io/github/carlos3274/ledger_platform/`.)

## V3 migration
```sql
-- seq orders an account's statement. It is monotonic PER ACCOUNT only because entries are
-- inserted while holding the account's row lock until commit (ADR-0003, spec 002 rule 2).
-- Keep the default CACHE 1: a per-session sequence cache would hand out out-of-order values.
ALTER TABLE entries
    ADD COLUMN seq           BIGINT GENERATED ALWAYS AS IDENTITY, -- fills existing rows (scan order)
    ADD COLUMN balance_after BIGINT;

ALTER TABLE entries ADD CONSTRAINT entries_seq_uq UNIQUE (seq);

-- Backfill: running balance per account in seq order (the one UPDATE ever run on entries).
UPDATE entries e
SET balance_after = r.running
FROM (SELECT id,
             SUM(amount) OVER (PARTITION BY account_id ORDER BY seq
                               ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS running
      FROM entries) r
WHERE e.id = r.id;

ALTER TABLE entries ALTER COLUMN balance_after SET NOT NULL;

CREATE INDEX entries_account_seq_idx ON entries (account_id, seq);

-- Guard (see Q1): fail the migration if the last balance_after differs from accounts.balance.
DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM accounts a
             LEFT JOIN LATERAL (SELECT balance_after FROM entries
                                WHERE account_id = a.id ORDER BY seq DESC LIMIT 1) l ON true
             WHERE a.balance <> COALESCE(l.balance_after, 0)) THEN
    RAISE EXCEPTION 'V3 backfill: I4 does not hold (existing data violates I1)';
  END IF;
END $$;
```
Flyway runs all of this in one PostgreSQL transaction, so a failure leaves V2 untouched.

## Transfer flow (where `balance_after` is written)
In `TransferService.move`, after every validation, while the locks from `lockInIdOrder` are held:
```
long fromBalance = Math.subtractExact(from.balance(), amount);
long toBalance   = Math.addExact(to.balance(), amount);
transfers.insertEntry(id, transfer.id(), from.id(), -amount, fromBalance);
transfers.insertEntry(id, transfer.id(), to.id(),   amount, toBalance);
accounts.updateBalance(from.id(), fromBalance);
accounts.updateBalance(to.id(),   toBalance);
```
The same variable goes to both writes, so `balance_after == accounts.balance` by construction. Overflow is now detected before the inserts. The result is the same (`ArithmeticException`, full rollback), and the overflow test still holds.
`insertEntry` SQL: `INSERT INTO entries (id, transfer_id, account_id, amount, balance_after) VALUES (...)`. `seq` is generated.

## Queries
**`findById`**: `SELECT id, name, currency, balance, created_at FROM accounts WHERE id = :id` (plain read, no lock).

**Statement** (no transaction, no lock; two plain SELECTs):
1. `accountRepository.findById(id)` → 404 if empty; gives `currency`.
2. Entries page. The SQL is a shared base plus an optional cursor condition. Two separate SQL strings, because a `:cursor IS NULL` parameter has no type in PostgreSQL:
```sql
-- Ordering by seq is only correct because entries are inserted under the account lock
-- (AccountRepository.lockInIdOrder). Removing that lock breaks this order, not just balances.
SELECT e.id AS entry_id, e.transfer_id, e.amount, e.balance_after,
       CASE WHEN e.amount < 0 THEN t.to_account_id ELSE t.from_account_id END
           AS counterparty_account_id,
       e.created_at, e.seq
FROM entries e
JOIN transfers t ON t.id = e.transfer_id
WHERE e.account_id = :accountId
  [AND e.seq < :cursorSeq]          -- next pages only
ORDER BY e.seq DESC
LIMIT :limitPlusOne
```
Uses `entries_account_seq_idx` (backward index scan). I'll check this with `EXPLAIN` once on the test DB.
Slicing: if `rows.size() == limit + 1`, return the first `limit` rows and set `nextCursor = encode(rows[limit-1].seq)`. Otherwise `nextCursor = null`.

## Cursor
- Encode: `Base64.getUrlEncoder().withoutPadding().encodeToString(Long.toString(seq).getBytes(US_ASCII))`, e.g. seq 123 → `MTIz`.
- Decode → 400 (`ResponseStatusException(BAD_REQUEST, "Invalid cursor")`) when any of these hold:
  - base64url decoding fails;
  - the decoded text is not only digits;
  - `Long.parseLong` overflows;
  - the value is ≤ 0;
  - re-encoding the value doesn't give back the same string (rejects `+5`, `007` and padded variants).

## Error handling (ADR-0005)
- `web/ApiExceptionHandler`: unscoped `@RestControllerAdvice extends ResponseEntityExceptionHandler`. It takes over the two methods from `TransferExceptionHandler` unchanged: the `TransferRejectedException` status switch, and the generic 500 that logs and returns "Unexpected error".
- The parent class already returns Problem Details for:
  - `ResponseStatusException` (404 account, 400 cursor);
  - `MethodArgumentTypeMismatchException` (bad UUID in the path, non-numeric `limit`);
  - `HandlerMethodValidationException` (`limit` out of range);
  - `MethodArgumentNotValidException` (`POST /accounts`).
- `limit`: `@RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit`. Use Spring's built-in method validation and **no `@Validated`**: `@Validated` would raise `ConstraintViolationException`, which the parent class does not handle.
- Order of checks in the statement endpoint: parameters (400) first, then account lookup (404), the same order as spec 001.

## Tests (Testcontainers, postgres:18)
Test support:
- `LedgerTestSupport` becomes `public` (constructor and helpers too), so the `account` and `statement` test packages can fund accounts through the real `fund`.
- `assertInvariants()` gains I4:
  - **I4a (chain):** `SELECT id FROM (SELECT id, amount, balance_after, LAG(balance_after, 1, 0::bigint) OVER (PARTITION BY account_id ORDER BY seq) prev FROM entries) x WHERE balance_after <> prev + amount`
  - **I4b (latest):** the same LATERAL query as the migration guard.
- Every class that calls it in `@AfterEach` checks I4 automatically, including `TransferConcurrencyTest`.

| Test (class) | What it asserts | Mutation check |
|---|---|---|
| `AccountIntegrationTest.balanceIsReturnedAfterTransfers` | fund 1000, transfer 300 → GET shows 700 and 300 | `findById` maps a hardcoded `0 AS balance` → red |
| `AccountIntegrationTest.unknownIdReturns404` (changed) | 404, `application/problem+json`, body `status` = 404 | revert to `ResponseEntity.of` → red (no problem body) |
| `AccountIntegrationTest.invalidUuidReturns400` / `invalidCurrencyReturns400` (changed) | 400 Problem Details | keep the advice scoped to TransferController → red |
| `StatementIntegrationTest.pagesThrough120Entries` | 120 entries, limit=50 → sizes 50/50/20, ids equal the DB list `ORDER BY seq DESC`, last cursor null | cursor taken from the extra row (`rows[limit]`) instead of `rows[limit-1]` → a skipped entry → red. (OFFSET does not fail on static data, see Q3.) |
| `StatementIntegrationTest.newEntriesWhilePagingCauseNoDuplicatesOrMisses` | page 1, insert 5 entries, pages 2 and 3 → their union equals the original 120 in order with no duplicates; a fresh first page starts with the 5 new ones | replace keyset with `OFFSET` → 5 duplicates → red |
| `StatementIntegrationTest.debitAndCreditLines` | A funded 1000, A→B 300: A = [-300 / 700 / cp B, +1000 / 1000 / cp system]; B = [+300 / 300 / cp A] | swap the CASE branches → red; write `balanceAfter = old balance` → red |
| I4 inside `TransferConcurrencyTest` (no new test) | I4a/I4b after the double-spend and deadlock tests | add an unlocked `SELECT balance` before `lockInIdOrder` and use it for `balance_after` → red under concurrency |
| `StatementIntegrationTest.errors` (one test per case) | unknown account 404; `limit` = 0, 201, `abc` → 400; `cursor` = garbage, enc(0), enc(-1), `007` → 400; bad UUID → 400; each with problem+json and `status` | remove `@Max` (or the `> 0` check) → 200 → red; run once per validation |
| `StatementIntegrationTest.emptyAccount` | `items: []`, `nextCursor: null` (asserted on the raw JSON, so `null` must really be present) | always set `nextCursor` → red |
| Spec 001 suite (unchanged) | transfer errors keep the same status and body after the handler moves | protects ADR-0005's consequence |

## Verification
1. `./mvnw verify`: all tests green, including spec 001 tests (unchanged handler behavior) and I4 after every test.
2. Each mutation above: apply it, see the named test red, revert it, record the result in the PR description.
3. Backfill: run V3 on the local dev DB, which already has data (`docker compose up`, start the app). Then run the I4 SQL by hand.
4. `EXPLAIN` the page query on the test DB: it should do an Index Scan Backward on `entries_account_seq_idx`.

## Open questions (spec ambiguities) — my default in brackets
- **Q1** Backfill guard: should V3 fail if existing data violates I1 (so I4 can't hold)? [yes, `DO` block above]
- **Q2** "base64url encoding of seq": of the decimal text or of 8 raw bytes? [decimal text; padding omitted; non-canonical input rejected]
- **Q3** Test 2's mutation (OFFSET) only fails if entries are inserted between pages, which is exactly test 3. [test 2 uses the off-by-one cursor mutation instead; spec updated]
- **Q4** Precedence when the account is unknown **and** `limit`/`cursor` is bad. [400 first]
- **Q5** `?cursor=` (empty) and `?limit=` (empty): 400, or treat as absent? [empty cursor → 400; empty limit → Spring applies the default 50]
- **Q6** `POST /accounts` returns the same `Account` record, so it will now include `balance: 0`. Acceptable? [yes, additive]
- **Q7** A cursor that is a valid positive number but belongs to another account or is past the end: the spec doesn't say. [200 with what `seq < cursor` returns; the cursor is opaque, not validated against the account]
- **Q8** Counterparty for funding entries is the system account id, which exposes a system account id to clients. OK? [yes]
- **Q9** Spec says "recorded in the PR (template)", but the repo has no PR template. [record in the PR description; adding a template is a separate task]
- **Q10** Should the backfill get an automated test (Flyway migrate to V2, insert rows, migrate to V3)? [no, manual check in Verification step 3]
- **Q11** Making `TransferService` public (methods stay package-private) so other test packages can use `LedgerTestSupport`. OK? [yes; alternative: put the statement tests in the `transfer` test package]
