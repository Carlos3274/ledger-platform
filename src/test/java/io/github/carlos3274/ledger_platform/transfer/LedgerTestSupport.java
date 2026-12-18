package io.github.carlos3274.ledger_platform.transfer;

import java.util.List;
import java.util.UUID;

import io.github.carlos3274.ledger_platform.account.AccountRepository;

import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test helpers for the ledger. Money enters only through TransferService.fund, never by writing
 * balances with SQL, so balance == SUM(entries) holds from the first row.
 * Invariants are checked with SQL against the database, never with Java state.
 */
class LedgerTestSupport {

	record Entry(UUID accountId, long amount) {
	}

	private final JdbcClient jdbc;

	private final AccountRepository accounts;

	private final TransferService service;

	LedgerTestSupport(JdbcClient jdbc, AccountRepository accounts, TransferService service) {
		this.jdbc = jdbc;
		this.accounts = accounts;
		this.service = service;
	}

	UUID customerAccount(String currency) {
		return accounts.insert(UUID.randomUUID(), "customer", currency).id();
	}

	/** There is no API for system accounts, so they are inserted with SQL, always with balance 0. */
	UUID systemAccount(String currency) {
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO accounts (id, name, currency, system)
				VALUES (:id, 'system', :currency, true)
				""")
				.param("id", id)
				.param("currency", currency)
				.update();
		return id;
	}

	/** A new customer account holding the given amount, funded through the real service. */
	UUID fundedAccount(String currency, long amount) {
		UUID account = customerAccount(currency);
		fund(account, currency, amount);
		return account;
	}

	void fund(UUID account, String currency, long amount) {
		service.fund(UUID.randomUUID(), new TransferRequest(systemAccount(currency), account, amount, currency));
	}

	long balance(UUID account) {
		return jdbc.sql("SELECT balance FROM accounts WHERE id = :id")
				.param("id", account)
				.query(Long.class)
				.single();
	}

	int entryCount(UUID account) {
		return jdbc.sql("SELECT COUNT(*) FROM entries WHERE account_id = :id")
				.param("id", account)
				.query(Integer.class)
				.single();
	}

	int transferCount(UUID idempotencyKey) {
		return jdbc.sql("SELECT COUNT(*) FROM transfers WHERE idempotency_key = :key")
				.param("key", idempotencyKey)
				.query(Integer.class)
				.single();
	}

	List<Entry> entries(UUID transferId) {
		return jdbc.sql("SELECT account_id, amount FROM entries WHERE transfer_id = :id ORDER BY amount")
				.param("id", transferId)
				.query(Entry.class)
				.list();
	}

	/** I1, I2 and I3 over the whole database. */
	void assertInvariants() {
		List<UUID> i1 = jdbc.sql("""
				SELECT a.id
				FROM accounts a
				LEFT JOIN entries e ON e.account_id = a.id
				GROUP BY a.id, a.balance
				HAVING a.balance <> COALESCE(SUM(e.amount), 0)
				""")
				.query(UUID.class)
				.list();
		assertThat(i1).as("I1: accounts whose balance differs from the sum of their entries").isEmpty();

		List<UUID> i2 = jdbc.sql("""
				SELECT t.id
				FROM transfers t
				LEFT JOIN entries e ON e.transfer_id = t.id
				GROUP BY t.id
				HAVING COUNT(e.id) <> 2 OR COALESCE(SUM(e.amount), 0) <> 0
				""")
				.query(UUID.class)
				.list();
		assertThat(i2).as("I2: transfers without exactly two entries summing to zero").isEmpty();

		List<UUID> i3 = jdbc.sql("SELECT id FROM accounts WHERE NOT system AND balance < 0")
				.query(UUID.class)
				.list();
		assertThat(i3).as("I3: customer accounts with a negative balance").isEmpty();
	}

}
