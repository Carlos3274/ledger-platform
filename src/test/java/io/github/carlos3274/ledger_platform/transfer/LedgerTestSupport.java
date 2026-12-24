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
public class LedgerTestSupport {

	public record Entry(UUID accountId, long amount) {
	}

	private final JdbcClient jdbc;

	private final AccountRepository accounts;

	private final TransferService service;

	public LedgerTestSupport(JdbcClient jdbc, AccountRepository accounts, TransferService service) {
		this.jdbc = jdbc;
		this.accounts = accounts;
		this.service = service;
	}

	public UUID customerAccount(String currency) {
		return accounts.insert(UUID.randomUUID(), "customer", currency).id();
	}

	/** There is no API for system accounts, so they are inserted with SQL, always with balance 0. */
	public UUID systemAccount(String currency) {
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
	public UUID fundedAccount(String currency, long amount) {
		UUID account = customerAccount(currency);
		fund(account, currency, amount);
		return account;
	}

	/** Returns the new system account the money came from. */
	public UUID fund(UUID account, String currency, long amount) {
		UUID system = systemAccount(currency);
		service.fund(UUID.randomUUID(), new TransferRequest(system, account, amount, currency));
		return system;
	}

	public TransferResponse transfer(UUID from, UUID to, String currency, long amount) {
		return service.transfer(UUID.randomUUID(), new TransferRequest(from, to, amount, currency));
	}

	public long balance(UUID account) {
		return jdbc.sql("SELECT balance FROM accounts WHERE id = :id")
				.param("id", account)
				.query(Long.class)
				.single();
	}

	public int entryCount(UUID account) {
		return jdbc.sql("SELECT COUNT(*) FROM entries WHERE account_id = :id")
				.param("id", account)
				.query(Integer.class)
				.single();
	}

	public List<UUID> entryIdsNewestFirst(UUID account) {
		return jdbc.sql("SELECT id FROM entries WHERE account_id = :id ORDER BY seq DESC")
				.param("id", account)
				.query(UUID.class)
				.list();
	}

	public int transferCount(UUID idempotencyKey) {
		return jdbc.sql("SELECT COUNT(*) FROM transfers WHERE idempotency_key = :key")
				.param("key", idempotencyKey)
				.query(Integer.class)
				.single();
	}

	public List<Entry> entries(UUID transferId) {
		return jdbc.sql("SELECT account_id, amount FROM entries WHERE transfer_id = :id ORDER BY amount")
				.param("id", transferId)
				.query(Entry.class)
				.list();
	}

	/** I1, I2, I3 and I4 over the whole database. */
	public void assertInvariants() {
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

		// LAG reads the previous entry of the same account; the first entry starts from 0.
		List<UUID> i4Chain = jdbc.sql("""
				SELECT id
				FROM (SELECT id, amount, balance_after,
				             LAG(balance_after, 1, 0::bigint) OVER (PARTITION BY account_id ORDER BY seq) AS previous
				      FROM entries) chain
				WHERE balance_after <> previous + amount
				""")
				.query(UUID.class)
				.list();
		assertThat(i4Chain).as("I4: entries whose balance_after is not the previous one plus amount").isEmpty();

		List<UUID> i4Latest = jdbc.sql("""
				SELECT a.id
				FROM accounts a
				LEFT JOIN LATERAL (SELECT balance_after
				                   FROM entries
				                   WHERE account_id = a.id
				                   ORDER BY seq DESC
				                   LIMIT 1) last_entry ON true
				WHERE a.balance <> COALESCE(last_entry.balance_after, 0)
				""")
				.query(UUID.class)
				.list();
		assertThat(i4Latest).as("I4: accounts whose balance differs from their latest balance_after").isEmpty();
	}

}
