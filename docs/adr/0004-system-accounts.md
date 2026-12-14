# ADR-0004: System accounts and amended balance constraint

- **Status:** Accepted
- **Date:** 2026-12-13

## Context

ADR-0003 stores each account's balance and enforces "no overdraft" with
`CHECK (balance >= 0)`. All balances start at 0, so under that constraint no
transfer can ever succeed: there is no account allowed to send the first cent.

Money has to enter the ledger in a way that keeps the invariants true from the
first row:

- every transaction's entries sum to zero;
- an account's balance equals the sum of its entries;
- no customer account has a negative balance.

## Decision

**System accounts.** An account has a `system BOOLEAN NOT NULL DEFAULT false`
column. A system account is allowed to have a negative balance, which
represents money that came from outside the ledger.

**Amended constraint.** This ADR amends ADR-0003: `CHECK (balance >= 0)`
becomes `CHECK (system OR balance >= 0)`. The rest of ADR-0003 (stored balance,
pessimistic locking in a global order) is unchanged and applies to system
accounts too.

**Funding goes through the transfer service.** Money enters a customer account
by a normal transfer from a system account, which creates the two entries and
updates both balances. Seeding balances with raw SQL is forbidden.

## Alternatives considered

- **Seeding balances via SQL:** needs no schema change, but creates a balance
  with no entries behind it, which breaks `balance == SUM(entries)` from the
  start. Rejected.
- **Overdraft flag per account (e.g. `allow_overdraft`):** the constraint would
  look almost the same, but the name presents overdraft as a feature that any
  customer account could be given, which raises questions about limits and
  approval that are out of scope. `system` states why the account may go
  negative. Rejected.
- **Account type enum (e.g. `CUSTOMER`, `SYSTEM`):** more extensible, but only
  two kinds exist today and only one rule depends on the difference. Rejected
  for V1; a later migration can replace the boolean if more types appear.

## Consequences

- Tests fund customer accounts through the real transfer service, so the
  invariants hold from the first row.
- A system account has no lower limit: the database will not stop it from
  sending any amount. Any account marked `system` by mistake loses overdraft
  protection.
- The negative balances of system accounts show how much money has entered the
  ledger from outside. Across all accounts, balances sum to zero.
- A system account that funds many transfers is a **hot account** in the sense
  of ADR-0003: all of its writes serialize on one row.
- A deposit API is not covered and is left to a future spec.
