package io.github.bryannahabwe.momo.payment;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain SQL, because the locking is the interesting part and should be visible. */
@Repository
public class PaymentStore {

    public record HistoryLine(Instant at, String source, String note) {
    }

    private final JdbcClient db;

    PaymentStore(JdbcClient db) {
        this.db = db;
    }

    /**
     * False if the idempotency key is taken. When two requests with the same key arrive together,
     * the second insert waits here until the first one commits or rolls back.
     */
    boolean insert(UUID id, String idempotencyKey, Direction direction, PaymentRequest request, Duration firstCheckAfter) {
        return db.sql("""
                insert into payments (id, idempotency_key, direction, phone_number, amount, currency, reference,
                                      status, next_check_at)
                values (?, ?, ?, ?, ?, ?, ?, 'PENDING', now() + ? * interval '1 millisecond')
                on conflict (idempotency_key) do nothing""")
                .params(id, idempotencyKey, direction.name(), request.phoneNumber(), request.amount(),
                        request.currency(), request.reference(), firstCheckAfter.toMillis())
                .update() == 1;
    }

    Payment findByKey(String idempotencyKey) {
        return db.sql("select * from payments where idempotency_key = ?")
                .param(idempotencyKey)
                .query(Payment.class)
                .single();
    }

    public Optional<Payment> find(UUID id) {
        return db.sql("select * from payments where id = ?").param(id).query(Payment.class).optional();
    }

    /** Holds the row until the transaction ends, so only one caller can settle a payment. */
    Optional<Payment> findForUpdate(UUID id) {
        return db.sql("select * from payments where id = ? for update").param(id).query(Payment.class).optional();
    }

    void finish(UUID id, PaymentStatus status, String failureReason, Instant providerCompletedAt) {
        db.sql("""
                update payments set status = :status, failure_reason = :reason, provider_completed_at = :completedAt
                 where id = :id""")
                .param("status", status.name())
                .param("reason", failureReason)
                .param("completedAt", providerCompletedAt == null ? null : utc(providerCompletedAt))
                .param("id", id)
                .update();
    }

    /**
     * Takes a batch of payments that are due for a status check and pushes their next check back,
     * doubling the delay each time. SKIP LOCKED lets several instances share the work, and an instance
     * that dies mid-batch only delays those payments until their next check.
     */
    List<Payment> claimDueForCheck(int batchSize, Duration firstDelay, Duration maxDelay) {
        return db.sql("""
                update payments
                   set status_checks = status_checks + 1,
                       next_check_at = now() + least(:first * power(2, least(status_checks, 20)), :max)
                                               * interval '1 millisecond'
                 where id in (select id from payments
                               where status = 'PENDING' and next_check_at <= now()
                               order by next_check_at
                               limit :batch
                                 for update skip locked)
                returning *""")
                .param("first", firstDelay.toMillis())
                .param("max", maxDelay.toMillis())
                .param("batch", batchSize)
                .query(Payment.class)
                .list();
    }

    public List<Payment> findSucceededBetween(Instant from, Instant to) {
        return db.sql("""
                select * from payments
                 where status = 'SUCCEEDED' and provider_completed_at >= ? and provider_completed_at < ?""")
                .params(utc(from), utc(to))
                .query(Payment.class)
                .list();
    }

    void addHistory(UUID paymentId, String source, String note) {
        db.sql("insert into payment_history (payment_id, source, note) values (?, ?, ?)")
                .params(paymentId, source, note)
                .update();
    }

    List<HistoryLine> history(UUID paymentId) {
        return db.sql("select at, source, note from payment_history where payment_id = ? order by id")
                .param(paymentId)
                .query(HistoryLine.class)
                .list();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
