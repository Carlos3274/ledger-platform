package io.github.carlos3274.ledger_platform.account;

import java.time.OffsetDateTime;
import java.util.UUID;

public record Account(UUID id, String name, String currency, OffsetDateTime createdAt) {
}
