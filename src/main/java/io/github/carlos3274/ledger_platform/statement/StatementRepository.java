package io.github.carlos3274.ledger_platform.statement;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads take no locks: plain SELECTs only. */
@Repository
class StatementRepository {

	/** A statement line plus its seq, which only the cursor needs. */
	record Row(UUID entryId, UUID transferId, long amount, long balanceAfter, UUID counterpartyAccountId,
			OffsetDateTime createdAt, long seq) {

		StatementItem toItem() {
			return new StatementItem(entryId, transferId, amount, balanceAfter, counterpartyAccountId, createdAt);
		}

	}

	private static final String SELECT_ENTRIES = """
			SELECT e.id AS entry_id, e.transfer_id, e.amount, e.balance_after,
			       CASE WHEN e.amount < 0 THEN t.to_account_id ELSE t.from_account_id END
			           AS counterparty_account_id,
			       e.created_at, e.seq
			FROM entries e
			JOIN transfers t ON t.id = e.transfer_id
			WHERE e.account_id = :accountId
			""";

	// Ordering by seq is only correct because entries are inserted under the account lock
	// (AccountRepository.lockInIdOrder). Removing that lock breaks this order, not just balances.
	private static final String NEWEST_FIRST = """
			ORDER BY e.seq DESC
			LIMIT :maxRows
			""";

	private final JdbcClient jdbcClient;

	StatementRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	List<Row> findNewest(UUID accountId, int maxRows) {
		return jdbcClient.sql(SELECT_ENTRIES + NEWEST_FIRST)
				.param("accountId", accountId)
				.param("maxRows", maxRows)
				.query(Row.class)
				.list();
	}

	/** Keyset pagination: starts below the cursor, so entries added meanwhile cannot shift the page. */
	List<Row> findOlderThan(UUID accountId, long cursorSeq, int maxRows) {
		return jdbcClient.sql(SELECT_ENTRIES + "AND e.seq < :cursorSeq\n" + NEWEST_FIRST)
				.param("accountId", accountId)
				.param("cursorSeq", cursorSeq)
				.param("maxRows", maxRows)
				.query(Row.class)
				.list();
	}

}
