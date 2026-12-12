Scope: Is this service-layer only, or does it include a REST endpoint? (I recommend service-layer only and adding the endpoint in a later spec.) Is idempotency in or out? (I recommend a separate spec 002, so you learn one new thing at a time.)

Service Layer 

Inputs: from, to, amount. What type is the amount: BigDecimal or long in minor units (cents)? What scale? Is there a currency?
Big Decimal, 8 scale, one currency

Rules: amount > 0, from ≠ to, both accounts exist, no overdraft (ADR-0003).
Writes: which rows are inserted or updated, and why it all happens in one transaction.
one row inserted for all 

One row is inserted for each bank deposit and withdrawal, and balance column is updated. 

Locking: refer to ADR-0003; don't restate it.

Invariants: the entries of each transfer sum to zero; balance == SUM(entries); balance >= 0; the total money in the system doesn't change.

Error cases: a table with the case, the exception, and what's left in the DB (nothing).
Acceptance tests: the two mandatory ones from ADR-0003, plus the error cases.

Proof the tests can fail: for each mandatory test, which mutation turns it red?
mutation: Remove FOR ... UPDATE

⚠️ Think hard here. If the balance update is UPDATE ... SET balance = balance - :x, removing FOR UPDATE might not lose any updates. Why not? Which check in your design actually depends on the lock? Also, Postgres doesn't hang on a deadlock. It aborts one transaction with SQLSTATE 40P01. So what should the concurrent test assert?

Out of scope: list it explicitly.