package io.github.bryannahabwe.momo;

import static io.github.bryannahabwe.momo.payment.PaymentStatus.FAILED;
import static io.github.bryannahabwe.momo.payment.PaymentStatus.SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;

class PaymentTest extends IntegrationTest {

    @Test
    void aCollectionIsBookedOnceTheProviderConfirmsIt() {
        ResponseEntity<JsonNode> response = collect(newKey(), NORMAL, 50_000);

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getBody().get("status").asString()).isEqualTo("PENDING");
        awaitStatus(idOf(response), SUCCEEDED);
        assertBalances(50_000, 0, 50_000);
    }

    @Test
    void aPayoutReservesTheMoneyFirstAndSettlesLater() {
        fundMerchant(50_000);

        UUID id = idOf(disburse(newKey(), NORMAL, 20_000));

        awaitStatus(id, SUCCEEDED);
        assertThat(ledgerEntriesOf(id)).containsExactly("PAYOUT_RESERVED", "PAYOUT_SETTLED");
        assertBalances(30_000, 0, 30_000);
    }

    @Test
    void aDeclinedPayoutGivesTheMoneyBack() {
        fundMerchant(50_000);

        UUID id = idOf(disburse(newKey(), DECLINED, 20_000));

        awaitStatus(id, FAILED);
        assertThat(ledgerEntriesOf(id)).containsExactly("PAYOUT_RESERVED", "PAYOUT_RELEASED");
        assertBalances(50_000, 0, 50_000);
    }

    @Test
    void aPayoutTheProviderRefusesFailsStraightAway() {
        fundMerchant(50_000);

        ResponseEntity<JsonNode> response = disburse(newKey(), REFUSED, 20_000);

        assertThat(response.getBody().get("status").asString()).isEqualTo("FAILED");
        assertThat(response.getBody().get("failureReason").asString()).isEqualTo("PROVIDER_REFUSED_400");
        assertBalances(50_000, 0, 50_000);
    }

    @Test
    void repeatingARequestReturnsTheSamePaymentAndSendsNothing() {
        String key = newKey();
        UUID first = idOf(collect(key, NORMAL, 50_000));

        ResponseEntity<JsonNode> second = collect(key, NORMAL, 50_000);

        assertThat(second.getStatusCode().value()).isEqualTo(200);
        assertThat(idOf(second)).isEqualTo(first);
        assertThat(PROVIDER.transactions()).hasSize(1);
    }

    @Test
    void aKeyCannotBeReusedForADifferentPayment() {
        String key = newKey();
        collect(key, NORMAL, 50_000);

        assertThat(collect(key, NORMAL, 60_000).getStatusCode().value()).isEqualTo(422);
        assertThat(disburse(key, NORMAL, 50_000).getStatusCode().value()).isEqualTo(422);
        assertThat(PROVIDER.transactions()).hasSize(1);
    }

    @Test
    void manyCopiesOfOneRequestAtOnceMakeOnePayment() throws Exception {
        String key = newKey();
        Callable<ResponseEntity<JsonNode>> request = () -> collect(key, NORMAL, 50_000);

        List<ResponseEntity<JsonNode>> responses = atTheSameTime(Collections.nCopies(20, request));

        assertThat(responses).extracting(IntegrationTest::idOf).containsOnly(idOf(responses.getFirst()));
        assertThat(responses).filteredOn(r -> r.getStatusCode().value() == 201).hasSize(1);
        assertThat(PROVIDER.transactions()).hasSize(1);
        awaitStatus(idOf(responses.getFirst()), SUCCEEDED);
        assertBalances(50_000, 0, 50_000);
    }

    @Test
    void payoutsAtOnceCannotSpendTheSameMoneyTwice() throws Exception {
        fundMerchant(100_000);
        Callable<ResponseEntity<JsonNode>> request = () -> disburse(newKey(), NORMAL, 30_000);

        List<ResponseEntity<JsonNode>> responses = atTheSameTime(Collections.nCopies(10, request));

        List<ResponseEntity<JsonNode>> accepted =
                responses.stream().filter(r -> r.getStatusCode().value() == 201).toList();
        assertThat(accepted).hasSize(3);
        assertThat(responses).filteredOn(r -> r.getStatusCode().value() == 422).hasSize(7);
        accepted.forEach(r -> awaitStatus(idOf(r), SUCCEEDED));
        assertBalances(10_000, 0, 10_000);
    }

    @Test
    void aRequestWithoutAKeyOrWithBadDataIsRejected() {
        assertThat(collect(" ", NORMAL, 50_000).getStatusCode().value()).isEqualTo(400);
        assertThat(collect(newKey(), "0770000010", 50_000).getStatusCode().value()).isEqualTo(400);
        assertThat(collect(newKey(), NORMAL, 0).getStatusCode().value()).isEqualTo(400);
        assertThat(PROVIDER.transactions()).isEmpty();
    }
}
