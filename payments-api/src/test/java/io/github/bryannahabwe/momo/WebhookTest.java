package io.github.bryannahabwe.momo;

import static io.github.bryannahabwe.momo.payment.PaymentStatus.FAILED;
import static io.github.bryannahabwe.momo.payment.PaymentStatus.PENDING;
import static io.github.bryannahabwe.momo.payment.PaymentStatus.SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.bryannahabwe.momo.simulator.ProviderSimulator;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;

class WebhookTest extends IntegrationTest {

    @Test
    void aRepeatedWebhookIsAcknowledgedAndAppliedOnce() throws Exception {
        UUID id = idOf(collect(newKey(), ANSWER_LOST, 50_000));
        Callable<Integer> delivery = () -> sendWebhook("event-1", id, SUCCEEDED, 50_000);

        assertThat(atTheSameTime(Collections.nCopies(8, delivery))).containsOnly(204);
        assertThat(delivery.call()).isEqualTo(204);

        assertThat(ledgerEntriesOf(id)).containsExactly("COLLECTION_SETTLED");
        assertThat(historyOf(id)).filteredOn(line -> line.startsWith("WEBHOOK")).containsExactly("WEBHOOK: SUCCEEDED");
        assertBalances(50_000, 0, 50_000);
    }

    @Test
    void aLatePendingWebhookDoesNotReopenASettledPayment() {
        UUID id = idOf(collect(newKey(), OUT_OF_ORDER_WEBHOOKS, 50_000));

        await().until(() -> historyOf(id).contains("WEBHOOK: provider says PENDING, nothing to do"));

        assertThat(historyOf(id)).containsSubsequence(
                "WEBHOOK: SUCCEEDED", "WEBHOOK: provider says PENDING, nothing to do");
        assertThat(statusOf(id)).isEqualTo(SUCCEEDED);
    }

    @Test
    void aFailureReportedAfterSuccessIsKeptForReconciliationNotApplied() {
        UUID id = idOf(collect(newKey(), NORMAL, 50_000));
        awaitStatus(id, SUCCEEDED);

        assertThat(sendWebhook(newKey(), id, FAILED, 50_000)).isEqualTo(204);

        assertThat(statusOf(id)).isEqualTo(SUCCEEDED);
        assertThat(historyOf(id)).last().asString().contains("CONFLICT");
        assertBalances(50_000, 0, 50_000);
    }

    @Test
    void aSuccessForADifferentAmountIsNotBooked() {
        UUID id = idOf(collect(newKey(), ANSWER_LOST, 50_000));

        assertThat(sendWebhook(newKey(), id, SUCCEEDED, 5_000)).isEqualTo(204);

        assertThat(statusOf(id)).isEqualTo(PENDING);
        assertBalances(0, 0, 0);
    }

    @Test
    void forgedAlteredAndOldWebhooksAreRejected() {
        UUID id = idOf(collect(newKey(), ANSWER_LOST, 50_000));
        String body = """
                {"eventId":"e","transaction":{"reference":"%s","status":"SUCCEEDED","amount":50000,"currency":"UGX"}}"""
                .formatted(id);
        String now = Long.toString(Instant.now().getEpochSecond());
        String old = Long.toString(Instant.now().minusSeconds(3600).getEpochSecond());

        assertThat(sendWebhook(now, "not-hex", body)).isEqualTo(401);
        assertThat(sendWebhook(now, ProviderSimulator.sign("wrong-secret", now, body), body)).isEqualTo(401);
        assertThat(sendWebhook(now, ProviderSimulator.sign(WEBHOOK_SECRET, now, body), body + " ")).isEqualTo(401);
        assertThat(sendWebhook(old, ProviderSimulator.sign(WEBHOOK_SECRET, old, body), body)).isEqualTo(401);
        assertThat(statusOf(id)).isEqualTo(PENDING);
    }
}
