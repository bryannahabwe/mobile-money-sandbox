package io.github.bryannahabwe.momo.payment;

import io.github.bryannahabwe.momo.ledger.EntryType;
import io.github.bryannahabwe.momo.ledger.Ledger;
import io.github.bryannahabwe.momo.provider.ProviderTransaction;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only code that moves a payment out of PENDING. Webhooks, status checks and reconciliation all
 * end up here, in any order and any number of times, and the first final answer wins.
 */
@Component
public class Settlement {

    private static final Logger log = LoggerFactory.getLogger(Settlement.class);

    private final PaymentStore payments;
    private final Ledger ledger;

    Settlement(PaymentStore payments, Ledger ledger) {
        this.payments = payments;
        this.ledger = ledger;
    }

    /** Applies what the provider said. Returns true if this call is the one that settled the payment. */
    @Transactional
    public boolean apply(UUID paymentId, ProviderTransaction reported, String source) {
        Payment payment = payments.findForUpdate(paymentId).orElse(null);
        if (payment == null) {
            log.warn("{} reported {} for a payment we do not have: {}", source, reported.status(), paymentId);
            return false;
        }
        if (reported.status() == PaymentStatus.PENDING) {
            return ignore(payment, source, "provider says PENDING, nothing to do");
        }
        if (payment.status() == reported.status()) {
            return ignore(payment, source, "provider says " + reported.status() + " again, nothing to do");
        }
        if (payment.status() != PaymentStatus.PENDING) {
            log.warn("{} reported {} but payment {} is {}", source, reported.status(), paymentId, payment.status());
            return ignore(payment, source, "CONFLICT: provider says " + reported.status()
                    + ", left for reconciliation");
        }
        if (payment.amount() != reported.amount() || !payment.currency().equals(reported.currency())) {
            log.warn("{} reported a different amount for payment {}", source, paymentId);
            return ignore(payment, source, "CONFLICT: provider says %d %s, left for reconciliation"
                    .formatted(reported.amount(), reported.currency()));
        }
        finish(payment, reported.status(), reported.reason(), reported.completedAt(), source);
        return true;
    }

    /** Fails a payment that certainly never reached the provider. Does nothing if it is already final. */
    @Transactional
    public void failUnprocessed(UUID paymentId, String reason, String source) {
        Payment payment = payments.findForUpdate(paymentId).orElseThrow();
        if (payment.status() == PaymentStatus.PENDING) {
            finish(payment, PaymentStatus.FAILED, reason, null, source);
        }
    }

    private void finish(Payment payment, PaymentStatus status, String reason, Instant completedAt, String source) {
        payments.finish(payment.id(), status, reason, completedAt);
        payments.addHistory(payment.id(), source, status + (reason == null ? "" : ": " + reason));

        boolean succeeded = status == PaymentStatus.SUCCEEDED;
        if (payment.direction() == Direction.DISBURSEMENT) {
            ledger.post(payment.id(), succeeded ? EntryType.PAYOUT_SETTLED : EntryType.PAYOUT_RELEASED, payment.amount());
        } else if (succeeded) {
            ledger.post(payment.id(), EntryType.COLLECTION_SETTLED, payment.amount());
        }
    }

    private boolean ignore(Payment payment, String source, String note) {
        payments.addHistory(payment.id(), source, note);
        return false;
    }
}
