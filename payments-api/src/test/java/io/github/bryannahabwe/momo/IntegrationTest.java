package io.github.bryannahabwe.momo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.bryannahabwe.momo.ledger.Account;
import io.github.bryannahabwe.momo.ledger.Ledger;
import io.github.bryannahabwe.momo.payment.PaymentRequest;
import io.github.bryannahabwe.momo.payment.PaymentStatus;
import io.github.bryannahabwe.momo.simulator.ProviderSimulator;
import io.github.bryannahabwe.momo.simulator.Transaction;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

/**
 * Runs the API over HTTP against a real PostgreSQL and the provider simulator. The scheduled jobs are
 * off, so each test decides when a status check or a reconciliation happens.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "momo.jobs.enabled=false",
        "momo.provider.read-timeout=500ms",
        "momo.webhook.secret=" + IntegrationTest.WEBHOOK_SECRET
})
abstract class IntegrationTest {

    static final String WEBHOOK_SECRET = "test-secret";

    // Phone numbers that make the simulator misbehave. See Scenario in the simulator.
    static final String NORMAL = "256770000010";
    static final String DECLINED = "256770000001";
    static final String REFUSED = "256770000002";
    static final String ANSWER_LOST = "256770000003";
    static final String OUT_OF_ORDER_WEBHOOKS = "256770000005";
    static final String REQUEST_LOST = "256770000006";
    static final String WRONG_STATEMENT = "256770000007";

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");
    static final ProviderSimulator PROVIDER;

    static {
        POSTGRES.start();
        try {
            PROVIDER = new ProviderSimulator(new ProviderSimulator.Settings(
                    0, WEBHOOK_SECRET, Duration.ofMillis(100), Duration.ofMillis(1500)));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void providerUrl(DynamicPropertyRegistry registry) {
        registry.add("momo.provider.url", () -> "http://localhost:" + PROVIDER.port());
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient db;

    @Autowired
    Ledger ledger;

    RestClient api;

    @BeforeEach
    void startClean() {
        // In the order a webhook locks them, so one still in flight from the last test cannot deadlock with us.
        db.sql("truncate webhook_events, payments, payment_history, ledger_entries, ledger_lines, "
                + "reconciliations, reconciliation_mismatches").update();
        db.sql("update ledger_accounts set balance = 0").update();
        PROVIDER.reset();
        PROVIDER.sendWebhooksTo(URI.create("http://localhost:" + port + "/webhooks/provider"));
        api = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .defaultStatusHandler(status -> true, (_, _) -> { })
                .build();
    }

    /** Holds after every test, whatever it did: each balance is exactly what its ledger lines add up to. */
    @AfterEach
    void balancesMatchTheLedgerLines() {
        List<String> wrong = db.sql("""
                select a.code from ledger_accounts a left join ledger_lines l on l.account_code = a.code
                 group by a.code, a.balance, a.normal_side
                having a.balance <> coalesce(sum(case when l.side = a.normal_side then l.amount else -l.amount end), 0)""")
                .query(String.class).list();
        assertThat(wrong).as("accounts whose balance differs from their lines").isEmpty();
    }

    ResponseEntity<JsonNode> collect(String key, String phoneNumber, long amount) {
        return post("/collections", key, phoneNumber, amount);
    }

    ResponseEntity<JsonNode> disburse(String key, String phoneNumber, long amount) {
        return post("/disbursements", key, phoneNumber, amount);
    }

    private ResponseEntity<JsonNode> post(String path, String key, String phoneNumber, long amount) {
        return api.post().uri(path)
                .header("Idempotency-Key", key)
                .body(new PaymentRequest(phoneNumber, amount, "UGX", "INV-1"))
                .retrieve()
                .toEntity(JsonNode.class);
    }

    /** Gives the merchant money to pay out. */
    void fundMerchant(long amount) {
        awaitStatus(idOf(collect(newKey(), NORMAL, amount)), PaymentStatus.SUCCEEDED);
    }

    static String newKey() {
        return UUID.randomUUID().toString();
    }

    static UUID idOf(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode().is2xxSuccessful()).as("response %s", response).isTrue();
        return UUID.fromString(response.getBody().get("id").asString());
    }

    PaymentStatus statusOf(UUID id) {
        return PaymentStatus.valueOf(db.sql("select status from payments where id = ?").param(id)
                .query(String.class).single());
    }

    String failureReasonOf(UUID id) {
        return db.sql("select failure_reason from payments where id = ?").param(id).query(String.class).single();
    }

    void awaitStatus(UUID id, PaymentStatus status) {
        await().atMost(Duration.ofSeconds(10)).until(() -> statusOf(id) == status);
    }

    List<String> historyOf(UUID id) {
        return db.sql("select source || ': ' || note from payment_history where payment_id = ? order by id")
                .param(id).query(String.class).list();
    }

    List<String> ledgerEntriesOf(UUID id) {
        return db.sql("select type from ledger_entries where payment_id = ? order by created_at")
                .param(id).query(String.class).list();
    }

    void assertBalances(long merchant, long inFlight, long providerFloat) {
        assertThat(List.of(ledger.balanceOf(Account.MERCHANT_BALANCE), ledger.balanceOf(Account.PAYOUTS_IN_FLIGHT),
                ledger.balanceOf(Account.PROVIDER_FLOAT)))
                .as("merchant, in flight, provider float")
                .containsExactly(merchant, inFlight, providerFloat);
    }

    Transaction atProvider(UUID id) {
        return PROVIDER.transactions().stream()
                .filter(t -> t.reference().equals(id.toString())).findFirst().orElse(null);
    }

    void makeDueForCheck(UUID id) {
        db.sql("update payments set next_check_at = now() where id = ?").param(id).update();
    }

    /** Delivers a correctly signed webhook, as the provider would. */
    int sendWebhook(String eventId, UUID paymentId, PaymentStatus status, long amount) {
        String body = """
                {"eventId":"%s","transaction":{"reference":"%s","status":"%s","amount":%d,"currency":"UGX","completedAt":"%s"}}"""
                .formatted(eventId, paymentId, status, amount, Instant.now());
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        return sendWebhook(timestamp, ProviderSimulator.sign(WEBHOOK_SECRET, timestamp, body), body);
    }

    int sendWebhook(String timestamp, String signature, String body) {
        return api.post().uri("/webhooks/provider")
                .header("Content-Type", "application/json")
                .header("X-Webhook-Timestamp", timestamp)
                .header("X-Webhook-Signature", signature)
                .body(body)
                .retrieve()
                .toBodilessEntity()
                .getStatusCode().value();
    }

    /** Starts every call at the same moment and returns their results. */
    static <T> List<T> atTheSameTime(List<Callable<T>> calls) throws Exception {
        var barrier = new CyclicBarrier(calls.size());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : calls) {
                futures.add(executor.submit(() -> {
                    barrier.await();
                    return call.call();
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
