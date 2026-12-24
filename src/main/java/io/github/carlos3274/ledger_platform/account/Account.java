package io.github.carlos3274.ledger_platform.account;

import java.time.OffsetDateTime;
import java.util.UUID;

/** balance is in the currency's minor unit. */
public record Account(UUID id, String name, String currency, long balance, OffsetDateTime createdAt) {
}
