package io.github.carlos3274.ledger_platform.transfer;

import java.util.UUID;

import io.github.carlos3274.ledger_platform.TestcontainersConfiguration;
import io.github.carlos3274.ledger_platform.account.AccountRepository;
import io.github.carlos3274.ledger_platform.transfer.LedgerTestSupport.Entry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Spec 001 through HTTP. Not @Transactional: every request must really commit or roll back. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class TransferIntegrationTest {

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	AccountRepository accounts;

	@Autowired
	TransferService service;

	RestTestClient client;

	LedgerTestSupport ledger;

	UUID from;

	UUID to;

	@BeforeEach
	void setUp() {
		client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
		ledger = new LedgerTestSupport(jdbc, accounts, service);
		from = ledger.fundedAccount("BRL", 1000);
		to = ledger.customerAccount("BRL");
	}

	@AfterEach
	void invariantsHold() {
		ledger.assertInvariants();
	}

	@Test
	void happyPathMovesMoneyAndWritesBothEntries() {
		TransferResponse body = client.post().uri("/transfers")
				.contentType(MediaType.APPLICATION_JSON)
				.header("Idempotency-Key", newKey())
				.body(json(from, to, "300", "BRL"))
				.exchange()
				.expectStatus().isCreated()
				.expectBody(TransferResponse.class)
				.returnResult()
				.getResponseBody();
		assertThat(body).isNotNull();
		assertThat(body.transferId()).isNotNull();
		assertThat(body.fromAccountId()).isEqualTo(from);
		assertThat(body.toAccountId()).isEqualTo(to);
		assertThat(body.amount()).isEqualTo(300);
		assertThat(body.currency()).isEqualTo("BRL");
		assertThat(body.createdAt()).isNotNull();

		assertThat(ledger.balance(from)).isEqualTo(700);
		assertThat(ledger.balance(to)).isEqualTo(300);
		assertThat(ledger.entries(body.transferId()))
				.containsExactly(new Entry(from, -300), new Entry(to, 300));
	}

	@Test
	void replayReturnsTheSameBodyAndMovesMoneyOnce() {
		UUID key = UUID.randomUUID();

		var first = post(key.toString(), json(from, to, "300", "BRL"));
		var replay = post(key.toString(), json(from, to, "300", "BRL"));

		assertThat(first.getStatus().value()).isEqualTo(201);
		assertThat(replay.getStatus().value()).isEqualTo(201);
		assertThat(replay.getResponseBody()).isEqualTo(first.getResponseBody());
		assertThat(ledger.transferCount(key)).isEqualTo(1);
		assertThat(ledger.entryCount(from)).isEqualTo(2); // funding + this transfer
		assertThat(ledger.entryCount(to)).isEqualTo(1);
		assertThat(ledger.balance(from)).isEqualTo(700);
	}

	@Test
	void sameKeyWithDifferentPayloadReturns409() {
		UUID key = UUID.randomUUID();
		assertThat(post(key.toString(), json(from, to, "300", "BRL")).getStatus().value()).isEqualTo(201);

		assertRejectedAndNothingMoved(key.toString(), json(from, to, "301", "BRL"), 409);
		assertThat(ledger.transferCount(key)).isEqualTo(1);
	}

	@Test
	void missingIdempotencyKeyReturns400() {
		assertRejectedAndNothingMoved(null, json(from, to, "1", "BRL"), 400);
	}

	@Test
	void invalidIdempotencyKeyReturns400() {
		assertRejectedAndNothingMoved("not-a-uuid", json(from, to, "1", "BRL"), 400);
	}

	@Test
	void zeroAmountReturns400() {
		assertRejectedAndNothingMoved(newKey(), json(from, to, "0", "BRL"), 400);
	}

	@Test
	void negativeAmountReturns400() {
		assertRejectedAndNothingMoved(newKey(), json(from, to, "-1", "BRL"), 400);
	}

	@Test
	void decimalAmountReturns400InsteadOfTruncating() {
		assertRejectedAndNothingMoved(newKey(), json(from, to, "10.5", "BRL"), 400);
	}

	@Test
	void missingAmountReturns400() {
		assertRejectedAndNothingMoved(newKey(), """
				{"fromAccountId": "%s", "toAccountId": "%s", "currency": "BRL"}
				""".formatted(from, to), 400);
	}

	@Test
	void missingFromAccountReturns400() {
		assertRejectedAndNothingMoved(newKey(), """
				{"toAccountId": "%s", "amount": 1, "currency": "BRL"}
				""".formatted(to), 400);
	}

	@Test
	void missingToAccountReturns400() {
		assertRejectedAndNothingMoved(newKey(), """
				{"fromAccountId": "%s", "amount": 1, "currency": "BRL"}
				""".formatted(from), 400);
	}

	@Test
	void missingCurrencyReturns400() {
		assertRejectedAndNothingMoved(newKey(), """
				{"fromAccountId": "%s", "toAccountId": "%s", "amount": 1}
				""".formatted(from, to), 400);
	}

	@Test
	void invalidCurrencyFormatReturns400() {
		assertRejectedAndNothingMoved(newKey(), json(from, to, "1", "brl"), 400);
	}

	@Test
	void sameAccountReturns422() {
		assertRejectedAndNothingMoved(newKey(), json(from, from, "1", "BRL"), 422);
	}

	@Test
	void unknownSourceAccountReturns404() {
		assertRejectedAndNothingMoved(newKey(), json(UUID.randomUUID(), to, "1", "BRL"), 404);
	}

	@Test
	void unknownDestinationAccountReturns404() {
		assertRejectedAndNothingMoved(newKey(), json(from, UUID.randomUUID(), "1", "BRL"), 404);
	}

	@Test
	void systemAccountAsSourceReturns403AndMintsNothing() {
		UUID system = ledger.systemAccount("BRL");

		assertRejectedAndNothingMoved(newKey(), json(system, to, "500", "BRL"), 403);
		assertThat(ledger.balance(system)).isZero();
	}

	@Test
	void systemAccountAsDestinationReturns403() {
		UUID system = ledger.systemAccount("BRL");

		assertRejectedAndNothingMoved(newKey(), json(from, system, "1", "BRL"), 403);
		assertThat(ledger.balance(system)).isZero();
	}

	@Test
	void sourceCurrencyMismatchReturns422() {
		UUID eurSource = ledger.fundedAccount("EUR", 1000);

		assertRejectedAndNothingMoved(newKey(), json(eurSource, to, "1", "BRL"), 422);
		assertThat(ledger.balance(eurSource)).isEqualTo(1000);
	}

	@Test
	void destinationCurrencyMismatchReturns422() {
		UUID eurDestination = ledger.customerAccount("EUR");

		assertRejectedAndNothingMoved(newKey(), json(from, eurDestination, "1", "BRL"), 422);
		assertThat(ledger.balance(eurDestination)).isZero();
	}

	@Test
	void insufficientFundsReturns422() {
		assertRejectedAndNothingMoved(newKey(), json(from, to, "1001", "BRL"), 422);
	}

	@Test
	void failedRequestDoesNotConsumeTheKey() {
		String key = newKey();
		assertRejectedAndNothingMoved(key, json(from, to, "1500", "BRL"), 422);

		ledger.fund(from, "BRL", 500);

		assertThat(post(key, json(from, to, "1500", "BRL")).getStatus().value()).isEqualTo(201);
		assertThat(ledger.balance(to)).isEqualTo(1500);
	}

	@Test
	void balanceOverflowFailsWithoutMovingMoney() {
		ledger.fund(to, "BRL", Long.MAX_VALUE - 200);

		// The HTTP status alone cannot prove addExact: a wrapped balance would also fail (CHECK) with 500.
		assertRejectedAndNothingMoved(newKey(), json(from, to, "500", "BRL"), 500);
		assertThatThrownBy(() -> service.transfer(UUID.randomUUID(), new TransferRequest(from, to, 500L, "BRL")))
				.isInstanceOf(ArithmeticException.class);
		assertThat(ledger.balance(to)).isEqualTo(Long.MAX_VALUE - 200);
	}

	@Test
	void fundRefusesACustomerAccountAsSource() {
		assertThatThrownBy(() -> service.fund(UUID.randomUUID(), new TransferRequest(from, to, 1L, "BRL")))
				.isInstanceOf(IllegalArgumentException.class);

		assertThat(ledger.balance(from)).isEqualTo(1000);
		assertThat(ledger.balance(to)).isZero();
	}

	private void assertRejectedAndNothingMoved(String key, String json, int expectedStatus) {
		long fromBefore = ledger.balance(from);
		long toBefore = ledger.balance(to);
		int fromEntriesBefore = ledger.entryCount(from);
		int toEntriesBefore = ledger.entryCount(to);

		var result = post(key, json);

		assertThat(result.getStatus().value()).as("status, body: %s", result.getResponseBody())
				.isEqualTo(expectedStatus);
		assertThat(result.getResponseHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(ledger.balance(from)).isEqualTo(fromBefore);
		assertThat(ledger.balance(to)).isEqualTo(toBefore);
		assertThat(ledger.entryCount(from)).isEqualTo(fromEntriesBefore);
		assertThat(ledger.entryCount(to)).isEqualTo(toEntriesBefore);
	}

	private EntityExchangeResult<String> post(String key, String json) {
		var request = client.post().uri("/transfers").contentType(MediaType.APPLICATION_JSON);
		if (key != null) {
			request = request.header("Idempotency-Key", key);
		}
		return request.body(json).exchange().returnResult(String.class);
	}

	private static String json(UUID from, UUID to, String amount, String currency) {
		return """
				{"fromAccountId": "%s", "toAccountId": "%s", "amount": %s, "currency": "%s"}
				""".formatted(from, to, amount, currency);
	}

	private static String newKey() {
		return UUID.randomUUID().toString();
	}

}
