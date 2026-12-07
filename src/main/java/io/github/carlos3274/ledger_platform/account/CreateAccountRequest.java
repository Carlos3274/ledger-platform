package io.github.carlos3274.ledger_platform.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateAccountRequest(
		@NotBlank @Size(max = 100) String name,
		@NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency) {
}
