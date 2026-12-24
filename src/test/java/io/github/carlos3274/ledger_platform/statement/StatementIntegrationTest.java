package io.github.carlos3274.ledger_platform.statement;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import io.github.carlos3274.ledger_platform.TestcontainersConfiguration;
import io.github.carlos3274.ledger_platform.account.AccountRepository;
import io.github.carlos3274.ledger_platform.transfer.LedgerTestSupport;
import io.github.carlos3274.ledger_platform.transfer.TransferService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 002 through HTTP. Expected ids come from SQL (ORDER BY seq DESC), never from the API. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class StatementIntegrationTest {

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

	@BeforeEach
	void setUp() {
		client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
		ledger = new LedgerTestSupport(jdbc, accounts, service);
	}

	@AfterEach
	void invariantsHold() {
		ledger.assertInvariants();
	}

	@Test
	void pagesThrough120Entries() {
		UUID account = accountWithEntries(120);

		StatementResponse first = page(account, null);
		StatementResponse second = page(account, first.nextCursor());
		StatementResponse third = page(account, second.nextCursor());

		assertThat(first.items()).hasSize(50);
		assertThat(second.items()).hasSize(50);
		assertThat(third.items()).hasSize(20);
		assertThat(third.nextCursor()).isNull();
		assertThat(entryIds(first, second, third)).isEqualTo(ledger.entryIdsNewestFirst(account));
	}

	@Test
	void fullLastPageHasNoNextCursor() {
		UUID account = accountWithEntries(50);

		StatementResponse only = page(account, null);

		assertThat(only.items()).hasSize(50);
		assertThat(only.nextCursor()).isNull();
	}

	@Test
	void newEntriesWhilePagingCauseNoDuplicatesOrMisses() {
		UUID account = accountWithEntries(120);
		List<UUID> original = ledger.entryIdsNewestFirst(account);

		StatementResponse first = page(account, null);
		addEntries(account, 5);
		StatementResponse second = page(account, first.nextCursor());
		StatementResponse third = page(account, second.nextCursor());

		assertThat(entryIds(first, second, third)).isEqualTo(original);
		assertThat(third.nextCursor()).isNull();
		assertThat(entryIds(page(account, null))).isEqualTo(ledger.entryIdsNewestFirst(account).subList(0, 50))
				.doesNotContainAnyElementsOf(original.subList(45, 120));
	}

	@Test
	void debitAndCreditLines() {
		UUID from = ledger.customerAccount("BRL");
		UUID system = ledger.fund(from, "BRL", 1000);
		UUID to = ledger.customerAccount("BRL");
		UUID transferId = ledger.transfer(from, to, "BRL", 300).transferId();

		StatementResponse debited = page(from, null);
		assertThat(debited.accountId()).isEqualTo(from);
		assertThat(debited.currency()).isEqualTo("BRL");
		assertThat(debited.items()).hasSize(2);
		assertLine(debited.items().get(0), -300, 700, to);
		assertThat(debited.items().get(0).transferId()).isEqualTo(transferId);
		assertLine(debited.items().get(1), 1000, 1000, system);

		StatementResponse credited = page(to, null);
		assertThat(credited.items()).hasSize(1);
		assertLine(credited.items().get(0), 300, 300, from);
		assertThat(credited.items().get(0).transferId()).isEqualTo(transferId);
	}

	@Test
	void emptyAccountReturnsNoItemsAndANullCursor() {
		UUID account = ledger.customerAccount("BRL");

		String json = client.get().uri("/accounts/{id}/entries", account)
				.exchange()
				.expectStatus().isOk()
				.expectBody(String.class)
				.returnResult()
				.getResponseBody();

		// Raw JSON: a missing nextCursor field would also be read as null by a record.
		assertThat(json).contains("\"items\":[]", "\"nextCursor\":null");
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 200 })
	void limitsAtTheEdgesAreAccepted(int limit) {
		UUID account = accountWithEntries(2);

		client.get().uri("/accounts/{id}/entries?limit={limit}", account, limit)
				.exchange()
				.expectStatus().isOk()
				.expectBody().jsonPath("$.items.length()").isEqualTo(Math.min(limit, 2));
	}

	@Test
	void unknownAccountReturns404() {
		assertProblem("/accounts/" + UUID.randomUUID() + "/entries", 404);
	}

	@Test
	void invalidUuidReturns400() {
		assertProblem("/accounts/not-a-uuid/entries", 400);
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "-1", "201", "abc" })
	void badLimitReturns400(String limit) {
		assertProblem("/accounts/" + ledger.customerAccount("BRL") + "/entries?limit=" + limit, 400);
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "-1", "007", "+5", "abc", "9223372036854775808" })
	void cursorThatIsNotACanonicalPositiveNumberReturns400(String decoded) {
		String cursor = Base64.getUrlEncoder().withoutPadding()
				.encodeToString(decoded.getBytes(StandardCharsets.US_ASCII));
		assertProblem("/accounts/" + ledger.customerAccount("BRL") + "/entries?cursor=" + cursor, 400);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "***", "MQ==" })
	void cursorThatIsNotUnpaddedBase64UrlReturns400(String cursor) {
		assertProblem("/accounts/" + ledger.customerAccount("BRL") + "/entries?cursor=" + cursor, 400);
	}

	@Test
	void badParameterIsReportedBeforeUnknownAccount() {
		assertProblem("/accounts/" + UUID.randomUUID() + "/entries?cursor=***", 400);
	}

	private UUID accountWithEntries(int count) {
		UUID account = ledger.customerAccount("BRL");
		addEntries(account, count);
		return account;
	}

	private void addEntries(UUID account, int count) {
		for (int i = 0; i < count; i++) {
			ledger.fund(account, "BRL", 1);
		}
	}

	private StatementResponse page(UUID account, String cursor) {
		String uri = "/accounts/" + account + "/entries?limit=50" + (cursor == null ? "" : "&cursor=" + cursor);
		StatementResponse response = client.get().uri(uri)
				.exchange()
				.expectStatus().isOk()
				.expectBody(StatementResponse.class)
				.returnResult()
				.getResponseBody();
		assertThat(response).isNotNull();
		return response;
	}

	private static List<UUID> entryIds(StatementResponse... pages) {
		List<UUID> ids = new ArrayList<>();
		for (StatementResponse page : pages) {
			page.items().forEach(item -> ids.add(item.entryId()));
		}
		return ids;
	}

	private static void assertLine(StatementItem line, long amount, long balanceAfter, UUID counterparty) {
		assertThat(line.amount()).isEqualTo(amount);
		assertThat(line.balanceAfter()).isEqualTo(balanceAfter);
		assertThat(line.counterpartyAccountId()).isEqualTo(counterparty);
		assertThat(line.createdAt()).isNotNull();
	}

	private void assertProblem(String uri, int status) {
		client.get().uri(uri)
				.exchange()
				.expectStatus().isEqualTo(status)
				.expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody().jsonPath("$.status").isEqualTo(status);
	}

}
