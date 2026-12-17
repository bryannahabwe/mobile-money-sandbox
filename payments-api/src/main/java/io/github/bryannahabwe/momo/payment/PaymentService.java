package io.github.bryannahabwe.momo.payment;

import io.github.bryannahabwe.momo.ledger.EntryType;
import io.github.bryannahabwe.momo.ledger.Ledger;
import io.github.bryannahabwe.momo.provider.ProviderClient;
import io.github.bryannahabwe.momo.provider.SubmitResult;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PaymentService {

    public record Result(Payment payment, boolean replayed) {
    }

    private final PaymentStore payments;
    private final Settlement settlement;
    private final Ledger ledger;
    private final ProviderClient provider;
    private final TransactionTemplate transaction;
    private final StatusCheckProperties statusCheck;

    PaymentService(PaymentStore payments, Settlement settlement, Ledger ledger, ProviderClient provider,
                   TransactionTemplate transaction, StatusCheckProperties statusCheck) {
        this.payments = payments;
        this.settlement = settlement;
        this.ledger = ledger;
        this.provider = provider;
        this.transaction = transaction;
        this.statusCheck = statusCheck;
    }

    /**
     * Commits the payment as PENDING, then calls the provider once, outside any transaction. If the answer
     * is lost, or this process dies at any point after the commit, the payment is already in the state
     * that the status checker looks for.
     */
    public Result create(Direction direction, PaymentRequest request, String idempotencyKey) {
        Result result = transaction.execute(tx -> record(direction, request, idempotencyKey));
        if (result.replayed()) {
            return result;
        }

        UUID id = result.payment().id();
        switch (provider.submit(result.payment())) {
            case SubmitResult.Accepted() -> payments.addHistory(id, "SUBMIT", "accepted by the provider");
            case SubmitResult.Unknown(String cause) ->
                    payments.addHistory(id, "SUBMIT", "outcome unknown (" + cause + "), will ask the provider");
            case SubmitResult.NotProcessed(String reason) -> settlement.failUnprocessed(id, reason, "SUBMIT");
        }
        return new Result(get(id), false);
    }

    private Result record(Direction direction, PaymentRequest request, String idempotencyKey) {
        UUID id = UUID.randomUUID();
        if (!payments.insert(id, idempotencyKey, direction, request, statusCheck.firstAfter())) {
            Payment existing = payments.findByKey(idempotencyKey);
            if (!existing.matches(direction, request)) {
                throw new IdempotencyKeyReusedException();
            }
            return new Result(existing, true);
        }
        payments.addHistory(id, "API", "requested");
        if (direction == Direction.DISBURSEMENT) {
            ledger.post(id, EntryType.PAYOUT_RESERVED, request.amount());
        }
        return new Result(get(id), false);
    }

    public Payment get(UUID id) {
        return payments.find(id).orElseThrow(() -> new PaymentNotFoundException(id));
    }
}
