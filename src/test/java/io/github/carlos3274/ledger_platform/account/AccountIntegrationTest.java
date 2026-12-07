package io.github.carlos3274.ledger_platform.account;

import java.util.UUID;

import io.github.carlos3274.ledger_platform.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AccountIntegrationTest {

	@LocalServerPort
	int port;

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
	void unknownIdReturns404() {
		client.get().uri("/accounts/{id}", UUID.randomUUID())
				.exchange()
				.expectStatus().isNotFound();
	}

	@Test
	void invalidCurrencyReturns400() {
		client.post().uri("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.body(new CreateAccountRequest("Cash", "eur"))
				.exchange()
				.expectStatus().isBadRequest();
	}

}
