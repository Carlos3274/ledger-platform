package io.github.carlos3274.ledger_platform.transfer;

import java.time.OffsetDateTime;
import java.util.UUID;

record Transfer(UUID id, UUID idempotencyKey, String requestHash, UUID fromAccountId, UUID toAccountId,
		long amount, String currency, OffsetDateTime createdAt) {
}
