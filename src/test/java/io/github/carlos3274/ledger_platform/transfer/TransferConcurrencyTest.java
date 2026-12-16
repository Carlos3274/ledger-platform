package io.github.carlos3274.ledger_platform.transfer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import io.github.carlos3274.ledger_platform.TestcontainersConfiguration;
import io.github.carlos3274.ledger_platform.account.AccountRepository;
import io.github.carlos3274.ledger_platform.transfer.TransferRejectedException.Reason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrent transfers against a real PostgreSQL. All threads start together (CountDownLatch),
 * and results are checked with SQL, never with Java state.
 * At most 10 threads: the Hikari pool has 10 connections and waits only 3 s for a free one.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TransferConcurrencyTest {

	private static final int THREADS = 10;

	/** The result of one thread: either a value or the exception it threw. */
	record Outcome<T>(T value, Throwable error) {

		boolean succeeded() {
			return error == null;
		}

	}

	@Autowired
	JdbcClient jdbc;

	@Autowired
	AccountRepository accounts;

	@Autowired
	TransferService service;

	LedgerTestSupport ledger;

	@BeforeEach
	void setUp() {
		ledger = new LedgerTestSupport(jdbc, accounts, service);
	}

	@AfterEach
	void invariantsHold() {
		ledger.assertInvariants();
	}

	@RepeatedTest(5)
	void sameKeyFromManyThreadsCreatesExactlyOneTransfer() throws Exception {
		UUID from = ledger.fundedAccount("BRL", 1000);
		UUID to = ledger.customerAccount("BRL");
		UUID key = UUID.randomUUID();
		TransferRequest request = new TransferRequest(from, to, 100L, "BRL");

		List<Outcome<TransferResponse>> outcomes = runConcurrently(THREADS, i -> () -> service.transfer(key, request));

		assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
		assertThat(outcomes).extracting(outcome -> outcome.value().transferId()).containsOnly(
				outcomes.getFirst().value().transferId());
		assertThat(ledger.transferCount(key)).isEqualTo(1);
		assertThat(ledger.entries(outcomes.getFirst().value().transferId())).hasSize(2);
		assertThat(ledger.balance(from)).isEqualTo(900);
		assertThat(ledger.balance(to)).isEqualTo(100);
	}

	// Repeated: on a cold connection pool the first round can run almost serially and miss the race.
	@RepeatedTest(5)
	void concurrentSpendsCannotOverdraw() throws Exception {
		UUID from = ledger.fundedAccount("BRL", 100);
		UUID to = ledger.customerAccount("BRL");

		List<Outcome<TransferResponse>> outcomes = runConcurrently(THREADS,
				i -> () -> service.transfer(UUID.randomUUID(), new TransferRequest(from, to, 80L, "BRL")));

		assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
		assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded())
				.hasSize(THREADS - 1)
				.allSatisfy(outcome -> assertThat(outcome.error())
						.isInstanceOfSatisfying(TransferRejectedException.class,
								ex -> assertThat(ex.reason()).isEqualTo(Reason.INSUFFICIENT_FUNDS)));
		assertThat(ledger.balance(from)).isEqualTo(20);
		assertThat(ledger.balance(to)).isEqualTo(80);
		assertThat(ledger.entryCount(from)).isEqualTo(2); // funding + the one successful transfer
	}

	@Test
	void oppositeTransfersDoNotDeadlock() throws Exception {
		int threads = 8;
		int transfersPerThread = 50;
		UUID a = ledger.fundedAccount("BRL", 10_000);
		UUID b = ledger.fundedAccount("BRL", 10_000);

		// Even threads send A -> B, odd threads send B -> A, all touching the same two rows.
		List<Outcome<Integer>> outcomes = runConcurrently(threads, i -> () -> {
			UUID from = i % 2 == 0 ? a : b;
			UUID to = i % 2 == 0 ? b : a;
			for (int n = 0; n < transfersPerThread; n++) {
				service.transfer(UUID.randomUUID(), new TransferRequest(from, to, 1L, "BRL"));
			}
			return transfersPerThread;
		});

		// Without a global lock order, PostgreSQL aborts one side with 40P01 (deadlock detected).
		assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
		assertThat(ledger.balance(a) + ledger.balance(b)).isEqualTo(20_000);
		assertThat(ledger.entryCount(a) + ledger.entryCount(b))
				.isEqualTo(2 + 2 * threads * transfersPerThread); // 2 fundings + 2 entries per transfer
	}

	/**
	 * Starts {@code threads} tasks at the same moment and waits for all of them.
	 * {@code task} receives the thread index (0 to threads - 1), so each thread can do something different.
	 * A thread that throws becomes an Outcome with the error; a thread that hangs fails the test after 30 s.
	 */
	private <T> List<Outcome<T>> runConcurrently(int threads, IntFunction<Callable<T>> task) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		try {
			CountDownLatch ready = new CountDownLatch(threads);
			CountDownLatch start = new CountDownLatch(1);
			List<Future<T>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				Callable<T> work = task.apply(i);
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					return work.call();
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).as("all threads ready").isTrue();
			start.countDown();

			List<Outcome<T>> outcomes = new ArrayList<>();
			for (Future<T> future : futures) {
				try {
					outcomes.add(new Outcome<>(future.get(30, TimeUnit.SECONDS), null));
				}
				catch (ExecutionException ex) {
					outcomes.add(new Outcome<>(null, ex.getCause()));
				}
			}
			return outcomes;
		}
		finally {
			pool.shutdownNow();
		}
	}

}
