# ADR-0003: Stored balance with pessimistic locking

- **Status:** Accepted
- **Date:** 2026-12-10
- **Amended 2026-12-13:** the lock is `FOR NO KEY UPDATE`, see spec 001.

## Context

A transfer moves money between two accounts and must check that the source
account has enough funds. When two transfers touch the same account at the
same time, a naive read-check-write sequence causes lost updates: both
transactions read the same balance, both pass the check, and money is
created or lost.

We need to decide (1) how an account's balance is represented and (2) how
concurrent writes to the same account are serialized, so that the ledger
invariants always hold:

- every transaction's entries sum to zero;
- an account's balance equals the sum of its entries;
- concurrent transfers never create or lose money.

## Decision

**Balance model: stored column.** `accounts.balance` is updated in the same
database transaction that inserts the entries. Reading a balance is O(1) and
does not degrade as the entry history grows, and the funds check runs against
a single row that is already locked.

**Locking: pessimistic, in a global order.** Before changing any balance, the
transaction locks every account it touches with `SELECT ... FOR UPDATE`, one
row at a time, in ascending account id order. The ids are sorted in Java, not
with SQL `ORDER BY`, which does not guarantee lock acquisition order. The
global lock order is what makes the strategy deadlock-free; removing the sort
reintroduces deadlocks.

**Invariant `balance == SUM(entries)`:** proven by automated tests in Phase 1
and verified in production by a reconciliation job in Phase 2.

## Alternatives considered

- **Derived balance (`SUM(entries)` on every read):** single source of truth,
  but reads get slower as history grows, and the funds check still needs a
  lock. Rejected.
- **Snapshot + delta:** scales to very large histories, but adds complexity
  not justified at this stage. Rejected for V1.
- **Optimistic locking (`version` column + retry):** no waiting, but a
  transfer touches two rows, so conflicts are likely under contention and
  every caller needs retry logic. Rejected.
- **SERIALIZABLE isolation + retry:** simple SQL, but aborts are hard to
  predict, every write path needs retries, and the protected rows are not
  visible in the code, which conflicts with ADR-0002. Rejected.
- **Database trigger to enforce the invariant:** catches drift immediately,
  but hides business logic in the database (conflicts with ADR-0002).
  Rejected in favor of a reconciliation job.

## Consequences

- Balance and entries are two representations of the same truth, so the
  following tests are mandatory in Phase 1:
  - an invariant test asserting `balance == SUM(entries)` for every account;
  - a concurrent-transfer test (including opposite-direction transfers
    A→B and B→A) proving that no money is created or lost and no deadlock
    occurs.
- `CHECK (balance >= 0)` enforces "no overdraft" at the database level.
- Entries are immutable: corrections are made with reversing transactions,
  never `UPDATE` or `DELETE`.
- **Hot accounts** (e.g. a fee account credited by every transfer) serialize
  all writes on a single row. Accepted for V1. Revisit this decision if
  Phase 2 metrics or Phase 3 load tests show lock contention as a latency
  bottleneck; the threshold will be defined once baseline metrics exist.
  Candidate mitigations: split the hot account into sub-accounts, or post
  fees asynchronously in batches.
- Phase 2: a scheduled reconciliation job will verify `balance ==
  SUM(entries)` in production and raise an alert on any mismatch, catching
  drift from manual changes or future bugs.
