package io.github.carlos3274.ledger_platform.statement;

import java.util.List;
import java.util.UUID;

import io.github.carlos3274.ledger_platform.account.Account;
import io.github.carlos3274.ledger_platform.account.AccountRepository;
import io.github.carlos3274.ledger_platform.statement.StatementRepository.Row;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Not @Validated on purpose: Spring MVC already checks @Min and @Max and answers 400. With
 * @Validated a bad limit throws ConstraintViolationException instead, which would become a 500.
 */
@RestController
class StatementController {

	private final AccountRepository accounts;

	private final StatementRepository statements;

	StatementController(AccountRepository accounts, StatementRepository statements) {
		this.accounts = accounts;
		this.statements = statements;
	}

	/** Bad parameters (400) are reported before an unknown account (404). */
	@GetMapping("/accounts/{id}/entries")
	StatementResponse entries(@PathVariable UUID id,
			@RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
			@RequestParam(required = false) String cursor) {
		Long cursorSeq = (cursor == null) ? null : decode(cursor);
		Account account = accounts.findById(id)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));

		// One extra row tells whether there is a next page, without a COUNT.
		List<Row> rows = (cursorSeq == null) ? statements.findNewest(id, limit + 1)
				: statements.findOlderThan(id, cursorSeq, limit + 1);
		boolean hasNext = rows.size() > limit;
		List<Row> page = hasNext ? rows.subList(0, limit) : rows;
		String nextCursor = hasNext ? StatementCursor.encode(page.getLast().seq()) : null;
		return new StatementResponse(id, account.currency(), page.stream().map(Row::toItem).toList(), nextCursor);
	}

	private static long decode(String cursor) {
		try {
			return StatementCursor.decode(cursor);
		}
		catch (IllegalArgumentException ex) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor", ex);
		}
	}

}
