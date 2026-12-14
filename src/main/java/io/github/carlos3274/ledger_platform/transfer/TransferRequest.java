package io.github.carlos3274.ledger_platform.transfer;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

public record TransferRequest(
		@NotNull UUID fromAccountId,
		@NotNull UUID toAccountId,
		@NotNull @Positive Long amount,
		@NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency) {
}
