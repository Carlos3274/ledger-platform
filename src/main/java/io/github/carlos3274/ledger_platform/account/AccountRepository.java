package io.github.carlos3274.ledger_platform.account;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.JdbcUpdateAffectedIncorrectNumberOfRowsException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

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
				RETURNING id, name, currency, created_at
				""")
				.param("id", id)
				.param("name", name)
				.param("currency", currency)
				.query(Account.class)
				.single();
	}

	public Optional<Account> findById(UUID id) {
		return jdbcClient.sql("""
				SELECT id, name, currency, created_at
				FROM accounts
				WHERE id = :id
				""")
				.param("id", id)
				.query(Account.class)
				.optional();
	}

	/** Call only while holding the account's lock: the new balance overwrites the stored one. */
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

}
