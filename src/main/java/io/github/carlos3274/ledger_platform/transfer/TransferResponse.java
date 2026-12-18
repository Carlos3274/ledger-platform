package io.github.carlos3274.ledger_platform.transfer;

import java.time.OffsetDateTime;
import java.util.UUID;

public record TransferResponse(UUID transferId, UUID fromAccountId, UUID toAccountId, long amount, String currency,
		OffsetDateTime createdAt) {

	static TransferResponse from(Transfer transfer) {
		return new TransferResponse(transfer.id(), transfer.fromAccountId(), transfer.toAccountId(),
				transfer.amount(), transfer.currency(), transfer.createdAt());
	}

}
