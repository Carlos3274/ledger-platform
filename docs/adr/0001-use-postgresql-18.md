# ADR-0001: Use PostgreSQL 18 as the primary database

- Status: Accepted
- Date: 2026-12-02

## Context
The ledger needs a relational database with strong transactional
guarantees: ACID transactions, row-level locking (`SELECT ... FOR UPDATE`)
and unique constraints to enforce idempotency. It must run locally in
Docker and in integration tests via Testcontainers.

My production background is SQL Server. This project is also meant to
broaden my stack for international roles, where PostgreSQL is widely used.

## Decision
Use PostgreSQL 18, run locally with Docker Compose and in tests with
Testcontainers, using the same major version in both.

## Alternatives considered
- **SQL Server**: the database I know best, but it adds nothing new to my
  stack and is less common in the open-source/cloud-native ecosystem.
- **PostgreSQL 19**: newest release, but tooling support (drivers, Flyway,
  managed cloud offerings) may lag behind at first. To be revisited in Phase 3.
- **MySQL**: viable, but PostgreSQL's locking and `ON CONFLICT` support fit a
  ledger better, and it has the stronger ecosystem for this stack.

## Consequences
- I must learn where PostgreSQL behaves differently from SQL Server
  (MVCC, locking, isolation levels) instead of assuming it works the same.
- Flyway needs the PostgreSQL database module (`flyway-database-postgresql`).
- Local, test and (later) cloud environments must stay on the same major version.