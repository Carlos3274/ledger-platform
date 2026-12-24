package io.github.carlos3274.ledger_platform.transfer;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class TransferRepository {

	private final JdbcClient jdbcClient;

	TransferRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	/** Throws DuplicateKeyException if the idempotency key was already used by a committed transfer. */
	Transfer insert(UUID id, UUID idempotencyKey, String requestHash, TransferRequest request) {
		return jdbcClient.sql("""
				INSERT INTO transfers (id, idempotency_key, request_hash, from_account_id, to_account_id,
				                       amount, currency)
				VALUES (:id, :idempotencyKey, :requestHash, :fromAccountId, :toAccountId, :amount, :currency)
				RETURNING id, idempotency_key, request_hash, from_account_id, to_account_id,
				          amount, currency, created_at
				""")
				.param("id", id)
				.param("idempotencyKey", idempotencyKey)
				.param("requestHash", requestHash)
				.param("fromAccountId", request.fromAccountId())
				.param("toAccountId", request.toAccountId())
				.param("amount", request.amount())
				.param("currency", request.currency())
				.query(Transfer.class)
				.single();
	}

	Optional<Transfer> findByIdempotencyKey(UUID idempotencyKey) {
		return jdbcClient.sql("""
				SELECT id, idempotency_key, request_hash, from_account_id, to_account_id,
				       amount, currency, created_at
				FROM transfers
				WHERE idempotency_key = :idempotencyKey
				""")
				.param("idempotencyKey", idempotencyKey)
				.query(Transfer.class)
				.optional();
	}

	/**
	 * Signed amount: negative = debit, positive = credit.
	 * Call only while holding the account's lock: balanceAfter must be the same value written to
	 * accounts.balance, and seq is monotonic per account only because of that lock.
	 */
	void insertEntry(UUID id, UUID transferId, UUID accountId, long amount, long balanceAfter) {
		jdbcClient.sql("""
				INSERT INTO entries (id, transfer_id, account_id, amount, balance_after)
				VALUES (:id, :transferId, :accountId, :amount, :balanceAfter)
				""")
				.param("id", id)
				.param("transferId", transferId)
				.param("accountId", accountId)
				.param("amount", amount)
				.param("balanceAfter", balanceAfter)
				.update();
	}

}
