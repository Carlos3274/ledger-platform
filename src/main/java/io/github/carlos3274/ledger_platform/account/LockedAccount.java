package io.github.carlos3274.ledger_platform.account;

import java.util.UUID;

/** Account state read while holding its row lock, so the balance cannot change until commit. */
public record LockedAccount(UUID id, String currency, boolean system, long balance) {
}
