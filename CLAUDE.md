# Ledger Platform

Production-grade double-entry ledger for payment processing.
Built AI-native as a portfolio project. Status: initial setup.

## Rules
- Money is never `double` or `float`. Use `BigDecimal` or minor units.
  Fields are checked by `ArchitectureTest`.
- Ledger entries are immutable. Corrections are reversal entries.
- Accounts are locked only in `AccountRepository.lockInIdOrder`
  (`FOR NO KEY UPDATE`, ids sorted with one Java comparator). Never lock
  accounts anywhere else. Balances are updated only in
  `AccountRepository.updateBalance`, while holding those locks.
- Statement ordering (`entries.seq`) depends on that account lock: `seq` is
  monotonic per account only because entries are inserted while holding it.
  Removing the lock breaks the statement order as well as the balance.
- `entries.balance_after` is written only by the transfer, under the same lock,
  with the same value passed to `updateBalance`. Never compute it at read time.
- Architecture decisions live in `docs/adr/`.
- Keep changes small and focused on the task requested.