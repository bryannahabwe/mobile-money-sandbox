package io.github.bryannahabwe.momo;

import static io.github.bryannahabwe.momo.payment.PaymentStatus.FAILED;
import static io.github.bryannahabwe.momo.payment.PaymentStatus.SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.bryannahabwe.momo.reconciliation.Reconciliation;
import io.github.bryannahabwe.momo.reconciliation.Reconciliation.Kind;
import io.github.bryannahabwe.momo.reconciliation.Reconciliation.Mismatch;
import io.github.bryannahabwe.momo.simulator.Transaction;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReconciliationTest extends IntegrationTest {

    @Test
    void matchingBooksGiveACleanReport() {
        fundMerchant(50_000);
        awaitStatus(idOf(disburse(newKey(), NORMAL, 20_000)), SUCCEEDED);

        Reconciliation report = reconcileToday();

        assertThat(report.statementLines()).isEqualTo(2);
        assertThat(report.matched()).isEqualTo(2);
        assertThat(report.mismatches()).isEmpty();
    }

    @Test
    void everyKindOfMismatchIsReportedAndNothingIsCorrected() {
        UUID wrongAmount = idOf(collect(newKey(), WRONG_STATEMENT, 10_000));
        awaitStatus(wrongAmount, SUCCEEDED);
        UUID missing = idOf(collect(newKey(), NORMAL, 20_000));
        awaitStatus(missing, SUCCEEDED);
        UUID failedHere = idOf(collect(newKey(), DECLINED, 30_000));
        awaitStatus(failedHere, FAILED);

        PROVIDER.reset();
        addAtProvider(wrongAmount.toString(), WRONG_STATEMENT, 10_000);
        addAtProvider(failedHere.toString(), NORMAL, 30_000);
        addAtProvider("made-in-the-provider-portal", NORMAL, 40_000);

        Reconciliation report = reconcileToday();

        assertThat(report.matched()).isZero();
        assertThat(report.mismatches()).containsExactlyInAnyOrder(
                new Mismatch(wrongAmount.toString(), Kind.AMOUNT_DIFFERS, 10_500L, 10_000L),
                new Mismatch(missing.toString(), Kind.NOT_ON_STATEMENT, null, 20_000L),
                new Mismatch(failedHere.toString(), Kind.NOT_IN_LEDGER, 30_000L, null),
                new Mismatch("made-in-the-provider-portal", Kind.UNKNOWN_PAYMENT, 40_000L, null));
        assertBalances(30_000, 0, 30_000);
        assertThat(statusOf(failedHere)).isEqualTo(FAILED);
    }

    @Test
    void aPaymentStillPendingIsSettledFromTheStatement() {
        UUID id = idOf(collect(newKey(), ANSWER_LOST, 50_000));
        await().until(() -> atProvider(id).status().equals("SUCCEEDED"));

        Reconciliation report = reconcileToday();

        assertThat(report.settledLate()).isEqualTo(1);
        assertThat(report.matched()).isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo(SUCCEEDED);
        assertBalances(50_000, 0, 50_000);
    }

    @Test
    void runningADayAgainReplacesItsReport() {
        addAtProvider("made-in-the-provider-portal", NORMAL, 40_000);
        assertThat(reconcileToday().mismatches()).hasSize(1);
        PROVIDER.reset();

        reconcileToday();

        Reconciliation stored = api.get().uri("/reconciliations/{date}", today()).retrieve().body(Reconciliation.class);
        assertThat(stored.mismatches()).isEmpty();
        assertThat(stored.statementLines()).isZero();
    }

    private Reconciliation reconcileToday() {
        return api.put().uri("/reconciliations/{date}", today()).retrieve().body(Reconciliation.class);
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private static void addAtProvider(String reference, String phoneNumber, long amount) {
        PROVIDER.addTransaction(new Transaction(
                reference, "COLLECTION", phoneNumber, amount, "UGX", "SUCCEEDED", null, Instant.now()));
    }
}
