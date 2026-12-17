package io.github.bryannahabwe.momo.payment;

import io.github.bryannahabwe.momo.provider.ProviderClient;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/** Asks the provider about payments that are still PENDING. This is what resolves an unknown outcome. */
@Component
public class StatusChecker {

    private static final Logger log = LoggerFactory.getLogger(StatusChecker.class);

    private final PaymentStore payments;
    private final Settlement settlement;
    private final ProviderClient provider;
    private final StatusCheckProperties properties;

    StatusChecker(PaymentStore payments, Settlement settlement, ProviderClient provider,
                  StatusCheckProperties properties) {
        this.payments = payments;
        this.settlement = settlement;
        this.provider = provider;
        this.properties = properties;
    }

    public void checkDuePayments() {
        for (Payment payment : payments.claimDueForCheck(
                properties.batchSize(), properties.firstAfter(), properties.maxDelay())) {
            try {
                check(payment);
            } catch (RestClientException e) {
                log.warn("status check for payment {} failed, will try again: {}", payment.id(), e.getMessage());
            }
        }
    }

    private void check(Payment payment) {
        provider.find(payment.id()).ifPresentOrElse(
                reported -> settlement.apply(payment.id(), reported, "STATUS_CHECK"),
                () -> handleNotFound(payment));
    }

    /**
     * "Not found" right after a write can just mean the write is still on its way, so it only counts once
     * the payment is old enough. If the provider acts on it even later, reconciliation reports it.
     */
    private void handleNotFound(Payment payment) {
        if (payment.createdAt().plus(properties.notFoundAfter()).isBefore(Instant.now())) {
            settlement.failUnprocessed(payment.id(), "NEVER_REACHED_PROVIDER", "STATUS_CHECK");
        }
    }
}
