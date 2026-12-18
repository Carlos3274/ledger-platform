package io.github.carlos3274.ledger_platform.account;

import java.util.UUID;

import io.github.carlos3274.ledger_platform.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Locks and balance writes are only safe inside the caller's transaction: a lock taken in its own
 * transaction is released at once. No @Transactional here, so each call runs without one.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AccountRepositoryTest {

	@Autowired
	AccountRepository accounts;

	@Autowired
	JdbcClient jdbc;

	@Test
	void lockInIdOrderRefusesToRunOutsideATransaction() {
		UUID first = accounts.insert(UUID.randomUUID(), "first", "EUR").id();
		UUID second = accounts.insert(UUID.randomUUID(), "second", "EUR").id();

		assertThatThrownBy(() -> accounts.lockInIdOrder(first, second))
				.isInstanceOf(IllegalTransactionStateException.class);
	}

	@Test
	void updateBalanceRefusesToRunOutsideATransaction() {
		UUID id = accounts.insert(UUID.randomUUID(), "account", "EUR").id();

		assertThatThrownBy(() -> accounts.updateBalance(id, 100))
				.isInstanceOf(IllegalTransactionStateException.class);

		Long balance = jdbc.sql("SELECT balance FROM accounts WHERE id = :id")
				.param("id", id)
				.query(Long.class)
				.single();
		assertThat(balance).isZero();
	}

}
