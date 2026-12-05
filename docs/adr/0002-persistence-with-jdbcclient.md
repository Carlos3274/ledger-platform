# ADR-0002: Use JdbcClient for persistence

- Status: Accepted
- Date: 2026-12-05

## Context
The ledger's correctness depends on two things: idempotent requests and a
deterministic lock order when concurrent transfers touch the same accounts.
Ledger entries are insert-only. To reason about these guarantees, the SQL
that actually runs must be visible in the code, not generated at runtime.

## Decision
Use Spring's `JdbcClient` with hand-written SQL. Flyway owns the schema.
Rows map to Java records. No ORM and no Lombok.

## Alternatives considered
- **Spring Data JPA**: less boilerplate for CRUD and relationships, but
  dirty checking and flush order mean Hibernate decides when SQL runs,
  which hides when rows are locked or written.
- **Spring Data JDBC**: a middle ground with no lazy loading or dirty
  checking, but SQL is still generated, and ⚠️ saving an aggregate deletes
  and re-inserts its child rows, which conflicts with insert-only entries.

## Consequences
- More code to maintain: hand-written SQL and row mapping.
- Every statement is explicit, so lock order and idempotency
  (`ON CONFLICT`) can be read and reviewed directly in the code, and the
  SQL in the logs matches the SQL in the code.
- ⚠️ SQL in strings is not checked at compile time: every repository
  method must be covered by a Testcontainers integration test.
- ⚠️ SQL is PostgreSQL-specific (`ON CONFLICT`, `FOR UPDATE`); accepted
  given ADR-0001.
- Visible SQL does not prove correctness: lock ordering must be proven
  by a concurrent-transfer invariant test in Phase 1.