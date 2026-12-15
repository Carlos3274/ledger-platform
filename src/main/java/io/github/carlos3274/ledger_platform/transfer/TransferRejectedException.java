package io.github.carlos3274.ledger_platform.transfer;

/** A business rule refused the transfer. Nothing was moved: the transaction was rolled back. */
class TransferRejectedException extends RuntimeException {

	enum Reason {
		SAME_ACCOUNT("fromAccountId and toAccountId must be different"),
		KEY_REUSED("Idempotency-Key was already used with a different request"),
		ACCOUNT_NOT_FOUND("Account not found"),
		SYSTEM_ACCOUNT("System accounts cannot be used in a transfer"),
		CURRENCY_MISMATCH("Currency does not match the account"),
		INSUFFICIENT_FUNDS("Insufficient funds");

		private final String message;

		Reason(String message) {
			this.message = message;
		}

	}

	private final Reason reason;

	TransferRejectedException(Reason reason) {
		super(reason.message);
		this.reason = reason;
	}

	Reason reason() {
		return reason;
	}

}
