package io.github.carlos3274.ledger_platform.transfer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error from TransferController into RFC 9457 Problem Details.
 * The parent class covers Spring MVC errors (missing header, invalid body, validation) as 400.
 * Scoped to TransferController so the /accounts error format does not change.
 */
@RestControllerAdvice(assignableTypes = TransferController.class)
class TransferExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(TransferExceptionHandler.class);

	@ExceptionHandler(TransferRejectedException.class)
	ProblemDetail handleRejected(TransferRejectedException ex) {
		HttpStatus status = switch (ex.reason()) {
			case SAME_ACCOUNT, CURRENCY_MISMATCH, INSUFFICIENT_FUNDS -> HttpStatus.UNPROCESSABLE_CONTENT;
			case KEY_REUSED -> HttpStatus.CONFLICT;
			case ACCOUNT_NOT_FOUND -> HttpStatus.NOT_FOUND;
			case SYSTEM_ACCOUNT -> HttpStatus.FORBIDDEN;
		};
		return ProblemDetail.forStatusAndDetail(status, ex.getMessage());
	}

	/** Anything else (overflow, database failure): the transaction was rolled back, nothing moved. */
	@ExceptionHandler(Exception.class)
	ProblemDetail handleUnexpected(Exception ex) {
		log.error("Transfer failed unexpectedly", ex);
		return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error");
	}

}
