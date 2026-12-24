package io.github.carlos3274.ledger_platform.statement;

import java.time.OffsetDateTime;
import java.util.UUID;

/** One statement line. Signed amount: negative = debit, positive = credit. */
public record StatementItem(UUID entryId, UUID transferId, long amount, long balanceAfter,
		UUID counterpartyAccountId, OffsetDateTime createdAt) {
}
