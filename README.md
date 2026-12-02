# Ledger Platform

A double-entry ledger for payment processing, built in Java.

**Status:** In active development

## Why this project

Ledger Platform aims to be a production-grade double-entry ledger for payment processing, built AI-native: AI assistance is part of the design and implementation workflow from the start.

Core design principles:

- Money is never `double` or `float`; amounts use `BigDecimal` or minor units.
- Ledger entries are immutable; corrections are made with reversal entries.
- Architecture decisions will be recorded in `docs/adr/`.

## Roadmap

- [x] Project setup
- [ ] Core ledger
- [ ] Event-driven services
- [ ] Observability
- [ ] Kubernetes & cloud deploy
