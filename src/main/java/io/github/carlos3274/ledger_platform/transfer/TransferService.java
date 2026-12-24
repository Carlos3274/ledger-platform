package io.github.carlos3274.ledger_platform.transfer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import io.github.carlos3274.ledger_platform.account.AccountRepository;
import io.github.carlos3274.ledger_platform.account.LockedAccount;
import io.github.carlos3274.ledger_platform.transfer.TransferRejectedException.Reason;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves money between two accounts, exactly once per idempotency key.
 * Not @Transactional on purpose: the transaction is opened and closed explicitly below,
 * so the replay lookup can run after a unique violation has rolled it back.
 * The class is public, but its methods are not: other packages cannot call transfer() or fund().
 */
@Service
public class TransferService {

	private enum Operation {
		TRANSFER, FUND
	}

	private final TransferRepository transfers;

	private final AccountRepository accounts;

	private final TransactionTemplate transaction;

	TransferService(TransferRepository transfers, AccountRepository accounts,
			PlatformTransactionManager transactionManager) {
		this.transfers = transfers;
		this.accounts = accounts;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/** Customer transfer, used by the HTTP API. System accounts are refused on both sides. */
	TransferResponse transfer(UUID idempotencyKey, TransferRequest request) {
		return execute(Operation.TRANSFER, idempotencyKey, request);
	}

	/** Internal funding from a system account to a customer account. Never expose it over HTTP. */
	TransferResponse fund(UUID idempotencyKey, TransferRequest request) {
		return execute(Operation.FUND, idempotencyKey, request);
	}

	private TransferResponse execute(Operation operation, UUID idempotencyKey, TransferRequest request) {
		if (request.fromAccountId().equals(request.toAccountId())) {
			throw new TransferRejectedException(Reason.SAME_ACCOUNT);
		}
		String requestHash = requestHash(operation, request);
		try {
			Transfer transfer = transaction.execute(status -> move(operation, idempotencyKey, requestHash, request));
			return TransferResponse.from(transfer);
		}
		catch (DuplicateKeyException ex) {
			// The transaction above is already rolled back; this read runs on its own.
			Transfer original = transfers.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> ex);
			if (!original.requestHash().equals(requestHash)) {
				throw new TransferRejectedException(Reason.KEY_REUSED);
			}
			return TransferResponse.from(original);
		}
	}

	/** Runs inside one transaction. Any exception rolls back everything, including the transfer row. */
	private Transfer move(Operation operation, UUID idempotencyKey, String requestHash, TransferRequest request) {
		Transfer transfer = transfers.insert(UUID.randomUUID(), idempotencyKey, requestHash, request);

		Map<UUID, LockedAccount> locked = accounts.lockInIdOrder(request.fromAccountId(), request.toAccountId());
		LockedAccount from = locked.get(request.fromAccountId());
		LockedAccount to = locked.get(request.toAccountId());
		if (from == null || to == null) {
			throw new TransferRejectedException(Reason.ACCOUNT_NOT_FOUND);
		}
		checkSystemAccounts(operation, from, to);
		if (!request.currency().equals(from.currency()) || !request.currency().equals(to.currency())) {
			throw new TransferRejectedException(Reason.CURRENCY_MISMATCH);
		}
		long amount = request.amount();
		if (!from.system() && from.balance() < amount) {
			throw new TransferRejectedException(Reason.INSUFFICIENT_FUNDS);
		}

		// Computed once from the locked balances: the same value goes to entries.balance_after
		// and accounts.balance, so the two can never disagree (I4).
		long fromBalance = Math.subtractExact(from.balance(), amount);
		long toBalance = Math.addExact(to.balance(), amount);
		transfers.insertEntry(UUID.randomUUID(), transfer.id(), from.id(), -amount, fromBalance);
		transfers.insertEntry(UUID.randomUUID(), transfer.id(), to.id(), amount, toBalance);
		accounts.updateBalance(from.id(), fromBalance);
		accounts.updateBalance(to.id(), toBalance);
		return transfer;
	}

	private static void checkSystemAccounts(Operation operation, LockedAccount from, LockedAccount to) {
		switch (operation) {
			case TRANSFER -> {
				if (from.system() || to.system()) {
					throw new TransferRejectedException(Reason.SYSTEM_ACCOUNT);
				}
			}
			case FUND -> {
				if (!from.system() || to.system()) {
					throw new IllegalArgumentException(
							"fund requires a system account as source and a customer account as destination");
				}
			}
		}
	}

	/** SHA-256 of the parsed request, so JSON spacing and field order do not change it. */
	private static String requestHash(Operation operation, TransferRequest request) {
		String canonical = String.join("|", operation.name(), request.fromAccountId().toString(),
				request.toAccountId().toString(), request.amount().toString(), request.currency());
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is required by every Java runtime", ex);
		}
	}

}
