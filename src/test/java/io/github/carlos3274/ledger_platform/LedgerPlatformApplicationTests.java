package io.github.carlos3274.ledger_platform;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class LedgerPlatformApplicationTests {

	@Test
	void contextLoads() {
	}

}
