# Ledger Platform

Production-grade double-entry ledger for payment processing.
Built AI-native as a portfolio project. Status: initial setup.

## Rules
- Money is never `double` or `float`. Use `BigDecimal` or minor units.
- Ledger entries are immutable. Corrections are reversal entries.
- Accounts are locked only in `AccountRepository.lockInIdOrder`
  (`FOR NO KEY UPDATE`, ids sorted with one Java comparator). Never lock
  accounts anywhere else. Balances are updated only in
  `AccountRepository.updateBalance`, while holding those locks.
- Architecture decisions live in `docs/adr/`.
- Keep changes small and focused on the task requested.
