package io.github.bryannahabwe.momo.simulator;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import tools.jackson.databind.json.JsonMapper;

/**
 * A stand-in for a mobile-money provider. It keeps transactions in memory, answers writes with a 202
 * and tells the outcome later, through a signed webhook, a status lookup and a daily statement.
 * See {@link Scenario} for the ways it can be told to misbehave.
 *
 * <p>Plain JDK server on purpose: tests start it in the same JVM without a second Spring context.
 */
public final class ProviderSimulator implements AutoCloseable {

    public record Settings(int port, String webhookSecret, Duration settleAfter, Duration lateAnswer) {
    }

    private record PaymentRequest(String phoneNumber, long amount, String currency) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Map<String, Transaction> transactions = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Settings settings;
    private final WebhookSender webhooks;
    private final HttpServer server;
    private volatile URI webhookUrl;

    public ProviderSimulator(Settings settings) throws IOException {
        this.settings = settings;
        this.webhooks = new WebhookSender(settings.webhookSecret());
        this.server = HttpServer.create(new InetSocketAddress(settings.port()), 0);
        server.setExecutor(executor);
        server.createContext("/v1/collections", exchange -> handle(exchange, () -> accept(exchange, "COLLECTION")));
        server.createContext("/v1/disbursements", exchange -> handle(exchange, () -> accept(exchange, "DISBURSEMENT")));
        server.createContext("/v1/transactions/", exchange -> handle(exchange, () -> status(exchange)));
        server.createContext("/v1/statements/", exchange -> handle(exchange, () -> statement(exchange)));
        server.createContext("/health", exchange -> respond(exchange, 200, Map.of("status", "UP")));
        server.start();
    }

    public static void main(String[] args) throws IOException {
        Map<String, String> env = System.getenv();
        var simulator = new ProviderSimulator(new Settings(
                8081, env.get("WEBHOOK_SECRET"), Duration.ofSeconds(1), Duration.ofSeconds(6)));
        simulator.sendWebhooksTo(URI.create(env.get("WEBHOOK_URL")));
        System.out.println("provider simulator listening on " + simulator.port());
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void sendWebhooksTo(URI url) {
        this.webhookUrl = url;
    }

    public Collection<Transaction> transactions() {
        return List.copyOf(transactions.values());
    }

    /** Adds a transaction the caller never asked for, as if it had been made outside the API. */
    public void addTransaction(Transaction transaction) {
        transactions.put(transaction.reference(), transaction);
    }

    public void reset() {
        transactions.clear();
    }

    public static String sign(String secret, String timestamp, String body) {
        return WebhookSender.sign(secret, timestamp, body);
    }

    private void accept(HttpExchange exchange, String type) throws IOException, InterruptedException {
        String reference = exchange.getRequestHeaders().getFirst("X-Reference-Id");
        PaymentRequest request = JSON.readValue(exchange.getRequestBody().readAllBytes(), PaymentRequest.class);
        Scenario scenario = Scenario.forPhoneNumber(request.phoneNumber());

        if (scenario == Scenario.REFUSED) {
            respond(exchange, 400, Map.of("code", "PAYER_NOT_FOUND"));
            return;
        }
        if (scenario == Scenario.REQUEST_LOST) {
            respond(exchange, 503, Map.of("code", "SERVICE_UNAVAILABLE"));
            return;
        }

        var transaction = new Transaction(reference, type, request.phoneNumber(), request.amount(),
                request.currency(), "PENDING", null, null);
        if (transactions.putIfAbsent(reference, transaction) != null) {
            respond(exchange, 409, Map.of("code", "DUPLICATE_REFERENCE"));
            return;
        }
        executor.submit(() -> {
            settleLater(transaction, scenario);
            return null;
        });

        if (scenario == Scenario.ANSWER_LOST) {
            Thread.sleep(settings.lateAnswer());
        }
        respond(exchange, 202, Map.of("status", "PENDING"));
    }

    private void settleLater(Transaction pending, Scenario scenario) throws InterruptedException {
        Thread.sleep(settings.settleAfter());
        Transaction completed = scenario == Scenario.DECLINED
                ? pending.complete("FAILED", "PAYER_DECLINED")
                : pending.complete("SUCCEEDED", null);
        if (transactions.replace(completed.reference(), completed) == null) {
            return; // the simulator was reset in the meantime
        }

        String event = event(completed);
        switch (scenario) {
            case ANSWER_LOST -> { }
            case DUPLICATE_WEBHOOK -> {
                for (int i = 0; i < 3; i++) {
                    webhooks.deliver(webhookUrl, event);
                }
            }
            case OUT_OF_ORDER_WEBHOOKS -> {
                webhooks.deliver(webhookUrl, event);
                webhooks.deliver(webhookUrl, event(pending));
            }
            default -> webhooks.deliver(webhookUrl, event);
        }
    }

    private static String event(Transaction transaction) {
        return JSON.writeValueAsString(Map.of("eventId", UUID.randomUUID().toString(), "transaction", transaction));
    }

    private void status(HttpExchange exchange) throws IOException {
        Transaction transaction = transactions.get(lastSegment(exchange));
        if (transaction == null) {
            respond(exchange, 404, Map.of("code", "NOT_FOUND"));
        } else {
            respond(exchange, 200, transaction);
        }
    }

    /** Every transaction that succeeded on the given UTC day. */
    private void statement(HttpExchange exchange) throws IOException {
        LocalDate date = LocalDate.parse(lastSegment(exchange));
        List<Transaction> lines = transactions.values().stream()
                .filter(t -> t.status().equals("SUCCEEDED"))
                .filter(t -> t.completedAt().atZone(ZoneOffset.UTC).toLocalDate().equals(date))
                .map(t -> Scenario.forPhoneNumber(t.phoneNumber()) == Scenario.WRONG_STATEMENT
                        ? t.withAmount(t.amount() + 500) : t)
                .toList();
        respond(exchange, 200, lines);
    }

    private static String lastSegment(HttpExchange exchange) {
        String path = exchange.getRequestURI().getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private interface Handler {
        void run() throws IOException, InterruptedException;
    }

    private static void handle(HttpExchange exchange, Handler handler) throws IOException {
        try {
            handler.run();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            exchange.close();
        } catch (RuntimeException e) {
            respond(exchange, 400, Map.of("code", "BAD_REQUEST"));
        }
    }

    private static void respond(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (exchange; var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
