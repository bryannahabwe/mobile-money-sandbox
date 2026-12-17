package io.github.bryannahabwe.momo.reconciliation;

import io.github.bryannahabwe.momo.ledger.Ledger;
import io.github.bryannahabwe.momo.payment.Payment;
import io.github.bryannahabwe.momo.payment.PaymentStatus;
import io.github.bryannahabwe.momo.payment.PaymentStore;
import io.github.bryannahabwe.momo.payment.Settlement;
import io.github.bryannahabwe.momo.provider.ProviderClient;
import io.github.bryannahabwe.momo.provider.ProviderTransaction;
import io.github.bryannahabwe.momo.reconciliation.Reconciliation.Kind;
import io.github.bryannahabwe.momo.reconciliation.Reconciliation.Mismatch;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Compares the provider's statement with our ledger. It finishes payments that are still PENDING, since
 * the statement is a final answer, but it never corrects a disagreement: those are reported for a person.
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final ProviderClient provider;
    private final PaymentStore payments;
    private final Settlement settlement;
    private final Ledger ledger;
    private final ReconciliationStore store;

    ReconciliationService(ProviderClient provider, PaymentStore payments, Settlement settlement, Ledger ledger,
                          ReconciliationStore store) {
        this.provider = provider;
        this.payments = payments;
        this.settlement = settlement;
        this.ledger = ledger;
        this.store = store;
    }

    public Reconciliation reconcile(LocalDate date) {
        Instant ranAt = Instant.now();
        List<ProviderTransaction> statement = provider.statement(date);

        List<Mismatch> mismatches = new ArrayList<>();
        Set<String> onStatement = new HashSet<>();
        int settledLate = 0;

        for (ProviderTransaction line : statement) {
            onStatement.add(line.reference());
            Optional<Payment> payment = findPayment(line.reference());
            if (payment.isEmpty()) {
                mismatches.add(new Mismatch(line.reference(), Kind.UNKNOWN_PAYMENT, line.amount(), null));
                continue;
            }
            if (payment.get().status() == PaymentStatus.PENDING
                    && settlement.apply(payment.get().id(), line, "RECONCILIATION")) {
                settledLate++;
            }
            compareWithLedger(line, payment.get()).ifPresent(mismatches::add);
        }
        int matched = statement.size() - mismatches.size();

        for (Payment payment : payments.findSucceededBetween(startOf(date), earliest(startOf(date.plusDays(1)), ranAt))) {
            if (!onStatement.contains(payment.id().toString())) {
                mismatches.add(new Mismatch(payment.id().toString(), Kind.NOT_ON_STATEMENT, null, payment.amount()));
            }
        }

        var report = new Reconciliation(date, ranAt, statement.size(), matched, settledLate, mismatches);
        store.replace(report);
        if (!mismatches.isEmpty()) {
            log.error("reconciliation for {} found {} mismatches", date, mismatches.size());
        }
        return report;
    }

    private Optional<Mismatch> compareWithLedger(ProviderTransaction line, Payment payment) {
        if (line.amount() != payment.amount()) {
            return Optional.of(new Mismatch(line.reference(), Kind.AMOUNT_DIFFERS, line.amount(), payment.amount()));
        }
        Optional<Long> booked = ledger.amountMovedAtProvider(payment.id());
        if (booked.isEmpty()) {
            return Optional.of(new Mismatch(line.reference(), Kind.NOT_IN_LEDGER, line.amount(), null));
        }
        return booked.get() == line.amount()
                ? Optional.empty()
                : Optional.of(new Mismatch(line.reference(), Kind.AMOUNT_DIFFERS, line.amount(), booked.get()));
    }

    /** The provider may hold references that we did not create, and those need not be UUIDs. */
    private Optional<Payment> findPayment(String reference) {
        try {
            return payments.find(UUID.fromString(reference));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Instant startOf(LocalDate date) {
        return date.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    /** For a day that is not over, a payment that completes while we run may be too new for the statement. */
    private static Instant earliest(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    public Optional<Reconciliation> find(LocalDate date) {
        return store.find(date);
    }
}
