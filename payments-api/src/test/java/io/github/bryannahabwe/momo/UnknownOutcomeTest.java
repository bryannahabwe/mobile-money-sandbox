package io.github.bryannahabwe.momo;

import static io.github.bryannahabwe.momo.payment.PaymentStatus.FAILED;
import static io.github.bryannahabwe.momo.payment.PaymentStatus.PENDING;
import static io.github.bryannahabwe.momo.payment.PaymentStatus.SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.bryannahabwe.momo.payment.StatusChecker;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The provider's answer to a write was lost. The payment must end up right without sending it again. */
class UnknownOutcomeTest extends IntegrationTest {

    @Autowired
    StatusChecker statusChecker;

    @Test
    void aTimeoutAfterTheProviderPaidIsResolvedByAskingNotByPayingAgain() {
        fundMerchant(50_000);

        UUID id = idOf(disburse(newKey(), ANSWER_LOST, 20_000));
        assertThat(statusOf(id)).isEqualTo(PENDING);
        assertThat(historyOf(id)).last().asString().contains("outcome unknown");
        assertBalances(30_000, 20_000, 50_000);

        await().until(() -> atProvider(id).status().equals("SUCCEEDED"));
        makeDueForCheck(id);
        statusChecker.checkDuePayments();

        assertThat(statusOf(id)).isEqualTo(SUCCEEDED);
        assertThat(PROVIDER.transactions()).filteredOn(t -> t.type().equals("DISBURSEMENT")).hasSize(1);
        assertBalances(30_000, 0, 30_000);
    }

    @Test
    void retryingWithTheSameKeyAfterATimeoutDoesNotPayAgain() {
        fundMerchant(50_000);
        String key = newKey();
        UUID id = idOf(disburse(key, ANSWER_LOST, 20_000));

        assertThat(idOf(disburse(key, ANSWER_LOST, 20_000))).isEqualTo(id);

        assertThat(PROVIDER.transactions()).filteredOn(t -> t.type().equals("DISBURSEMENT")).hasSize(1);
    }

    @Test
    void aWriteThatNeverArrivedFailsOnlyAfterTheWaitingPeriod() {
        fundMerchant(50_000);
        UUID id = idOf(disburse(newKey(), REQUEST_LOST, 20_000));
        assertThat(statusOf(id)).isEqualTo(PENDING);

        makeDueForCheck(id);
        statusChecker.checkDuePayments();
        assertThat(statusOf(id)).as("too early to believe a 'not found'").isEqualTo(PENDING);
        assertBalances(30_000, 20_000, 50_000);

        db.sql("update payments set created_at = now() - interval '1 hour' where id = ?").param(id).update();
        makeDueForCheck(id);
        statusChecker.checkDuePayments();

        assertThat(statusOf(id)).isEqualTo(FAILED);
        assertThat(failureReasonOf(id)).isEqualTo("NEVER_REACHED_PROVIDER");
        assertBalances(50_000, 0, 50_000);
    }

    @Test
    void aWebhookAndAStatusCheckAtOnceSettleThePaymentOnce() throws Exception {
        fundMerchant(50_000);
        UUID id = idOf(disburse(newKey(), ANSWER_LOST, 20_000));
        await().until(() -> atProvider(id).status().equals("SUCCEEDED"));
        makeDueForCheck(id);

        Callable<Object> webhook = () -> sendWebhook(newKey(), id, SUCCEEDED, 20_000);
        Callable<Object> check = () -> {
            statusChecker.checkDuePayments();
            return "checked";
        };
        atTheSameTime(List.of(webhook, check, webhook, check));

        assertThat(statusOf(id)).isEqualTo(SUCCEEDED);
        assertThat(ledgerEntriesOf(id)).containsExactly("PAYOUT_RESERVED", "PAYOUT_SETTLED");
        assertBalances(30_000, 0, 30_000);
    }
}
