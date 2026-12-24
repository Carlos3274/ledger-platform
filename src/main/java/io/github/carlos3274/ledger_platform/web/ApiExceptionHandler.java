package io.github.carlos3274.ledger_platform.web;

import io.github.carlos3274.ledger_platform.transfer.TransferRejectedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error from every controller into RFC 9457 Problem Details (ADR-0005).
 * The parent class covers Spring MVC errors (validation, bad path or query values, malformed JSON)
 * and ResponseStatusException.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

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

	/** Anything else (overflow, database failure): log the cause, never send it to the client. */
	@ExceptionHandler(Exception.class)
	ProblemDetail handleUnexpected(Exception ex) {
		log.error("Request failed unexpectedly", ex);
		return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error");
	}

}
