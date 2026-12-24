package io.github.carlos3274.ledger_platform.account;

import java.util.UUID;

import io.github.carlos3274.ledger_platform.TestcontainersConfiguration;
import io.github.carlos3274.ledger_platform.transfer.LedgerTestSupport;
import io.github.carlos3274.ledger_platform.transfer.TransferService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AccountIntegrationTest {

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	AccountRepository accounts;

	@Autowired
	TransferService service;

	RestTestClient client;

	@BeforeEach
	void setUp() {
		client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
	}

	@Test
	void createdAccountCanBeRead() {
		var created = client.post().uri("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.body(new CreateAccountRequest("Cash", "EUR"))
				.exchange()
				.expectStatus().isCreated()
				.expectBody(Account.class)
				.returnResult();

		Account account = created.getResponseBody();
		assertThat(account).isNotNull();
		assertThat(account.id()).isNotNull();
		assertThat(account.name()).isEqualTo("Cash");
		assertThat(account.currency()).isEqualTo("EUR");
		assertThat(account.balance()).isZero();
		assertThat(account.createdAt()).isNotNull();

		var location = created.getResponseHeaders().getLocation();
		assertThat(location).hasPath("/accounts/" + account.id());

		client.get().uri(location.getPath())
				.exchange()
				.expectStatus().isOk()
				.expectBody(Account.class)
				.isEqualTo(account);
	}

	@Test
	void balanceIsReturnedAfterTransfers() {
		LedgerTestSupport ledger = new LedgerTestSupport(jdbc, accounts, service);
		UUID from = ledger.fundedAccount("BRL", 1000);
		UUID to = ledger.customerAccount("BRL");
		ledger.transfer(from, to, "BRL", 300);

		assertThat(balanceOverHttp(from)).isEqualTo(700);
		assertThat(balanceOverHttp(to)).isEqualTo(300);
		ledger.assertInvariants();
	}

	@Test
	void unknownIdReturns404() {
		assertProblem(client.get().uri("/accounts/{id}", UUID.randomUUID()).exchange(), 404);
	}

	@Test
	void invalidUuidReturns400() {
		assertProblem(client.get().uri("/accounts/not-a-uuid").exchange(), 400);
	}

	@Test
	void invalidCurrencyReturns400() {
		assertProblem(client.post().uri("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.body(new CreateAccountRequest("Cash", "eur"))
				.exchange(), 400);
	}

	private long balanceOverHttp(UUID id) {
		Account account = client.get().uri("/accounts/{id}", id)
				.exchange()
				.expectStatus().isOk()
				.expectBody(Account.class)
				.returnResult()
				.getResponseBody();
		assertThat(account).isNotNull();
		return account.balance();
	}

	private static void assertProblem(RestTestClient.ResponseSpec response, int status) {
		response.expectStatus().isEqualTo(status)
				.expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody().jsonPath("$.status").isEqualTo(status);
	}

}
