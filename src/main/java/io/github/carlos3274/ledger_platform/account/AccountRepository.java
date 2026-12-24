package io.github.carlos3274.ledger_platform.account;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.jdbc.JdbcUpdateAffectedIncorrectNumberOfRowsException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class AccountRepository {

	private final JdbcClient jdbcClient;

	AccountRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	public Account insert(UUID id, String name, String currency) {
		return jdbcClient.sql("""
				INSERT INTO accounts (id, name, currency)
				VALUES (:id, :name, :currency)
				RETURNING id, name, currency, balance, created_at
				""")
				.param("id", id)
				.param("name", name)
				.param("currency", currency)
				.query(Account.class)
				.single();
	}

	/** Plain read, no lock: never compute a new balance from this one. */
	public Optional<Account> findById(UUID id) {
		return jdbcClient.sql("""
				SELECT id, name, currency, balance, created_at
				FROM accounts
				WHERE id = :id
				""")
				.param("id", id)
				.query(Account.class)
				.optional();
	}

	/** Call only while holding the account's lock: the new balance overwrites the stored one. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void updateBalance(UUID id, long newBalance) {
		String sql = """
				UPDATE accounts
				SET balance = :newBalance
				WHERE id = :id
				""";
		int rows = jdbcClient.sql(sql)
				.param("id", id)
				.param("newBalance", newBalance)
				.update();
		if (rows != 1) {
			throw new JdbcUpdateAffectedIncorrectNumberOfRowsException(sql, 1, rows);
		}
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public Map<UUID, LockedAccount> lockInIdOrder(UUID first, UUID second) {

		List<UUID> orderedUuids = Stream.of(first, second)
				.distinct()
				.sorted()
				.toList();

		String sql = """
				SELECT id, currency, system, balance
				FROM accounts
				WHERE id = :id
				FOR NO KEY UPDATE
				""";

		Map<UUID, LockedAccount> lockedAccounts = new HashMap<>();

		for (UUID id : orderedUuids) {
			jdbcClient.sql(sql)
					.param("id", id)
					.query(LockedAccount.class)
					.optional()
					.ifPresent(account -> lockedAccounts.put(id, account));
		}

		return lockedAccounts;
	}

}
