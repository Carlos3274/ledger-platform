package io.github.carlos3274.ledger_platform.statement;

import java.util.List;
import java.util.UUID;

/** One page, newest first. nextCursor is null on the last page. */
public record StatementResponse(UUID accountId, String currency, List<StatementItem> items, String nextCursor) {
}
