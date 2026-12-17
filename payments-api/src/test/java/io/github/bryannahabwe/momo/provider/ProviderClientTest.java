package io.github.bryannahabwe.momo.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import io.github.bryannahabwe.momo.payment.Direction;
import io.github.bryannahabwe.momo.payment.Payment;
import io.github.bryannahabwe.momo.payment.PaymentStatus;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClient;

/** Every way a write can end, and proof that it is sent once in each of them. */
class ProviderClientTest {

    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;
    private HttpHandler behaviour;

    @BeforeEach
    void startProvider() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            behaviour.handle(exchange);
        });
        server.start();
    }

    @AfterEach
    void stopProvider() {
        server.stop(0);
    }

    @Test
    void acceptedIsAccepted() {
        assertThat(submitWhenAnswerIs(202)).isInstanceOf(SubmitResult.Accepted.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 422, 429})
    void aRefusalMeansNothingWasProcessed(int status) {
        assertThat(submitWhenAnswerIs(status)).isEqualTo(new SubmitResult.NotProcessed("PROVIDER_REFUSED_" + status));
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 409, 500, 502, 503, 504})
    void theseAnswersDoNotSayWhatHappened(int status) {
        assertThat(submitWhenAnswerIs(status)).isInstanceOf(SubmitResult.Unknown.class);
        assertThat(requests).hasValue(1);
    }

    @Test
    void aDroppedConnectionIsUnknownAndNotSentAgain() {
        behaviour = exchange -> exchange.close();

        assertThat(submit()).isInstanceOf(SubmitResult.Unknown.class);
        assertThat(requests).hasValue(1);
    }

    @Test
    void aReadTimeoutIsUnknownAndNotSentAgain() {
        behaviour = exchange -> {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        };

        assertThat(submit()).isInstanceOf(SubmitResult.Unknown.class);
        assertThat(requests).hasValue(1);
    }

    @Test
    void anUnreachableProviderMeansNothingWasSent() {
        server.stop(0);

        assertThat(submit()).isEqualTo(new SubmitResult.NotProcessed("PROVIDER_UNREACHABLE"));
    }

    private SubmitResult submitWhenAnswerIs(int status) {
        behaviour = exchange -> {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        };
        return submit();
    }

    private SubmitResult submit() {
        URI url = URI.create("http://localhost:" + server.getAddress().getPort());
        var client = new ProviderClient(RestClient.builder(),
                new ProviderProperties(url, Duration.ofMillis(500), Duration.ofMillis(300)));
        return client.submit(new Payment(UUID.randomUUID(), Direction.DISBURSEMENT, "256770000010", 1_000, "UGX",
                "INV-1", PaymentStatus.PENDING, null, Instant.now(), null));
    }
}
