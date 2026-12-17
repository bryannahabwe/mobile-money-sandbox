package io.github.bryannahabwe.momo.reconciliation;

import io.github.bryannahabwe.momo.reconciliation.Reconciliation.Mismatch;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class ReconciliationStore {

    private record Header(LocalDate statementDate, Instant ranAt, int statementLines, int matched, int settledLate) {
    }

    private final JdbcClient db;

    ReconciliationStore(JdbcClient db) {
        this.db = db;
    }

    @Transactional
    void replace(Reconciliation report) {
        // The upsert locks the day's row, so two runs for the same day cannot mix their mismatches.
        db.sql("""
                insert into reconciliations (statement_date, ran_at, statement_lines, matched, settled_late)
                values (?, ?, ?, ?, ?)
                on conflict (statement_date) do update
                   set ran_at = excluded.ran_at, statement_lines = excluded.statement_lines,
                       matched = excluded.matched, settled_late = excluded.settled_late""")
                .params(report.statementDate(), report.ranAt().atOffset(ZoneOffset.UTC), report.statementLines(),
                        report.matched(), report.settledLate())
                .update();
        db.sql("delete from reconciliation_mismatches where statement_date = ?").param(report.statementDate()).update();
        for (Mismatch mismatch : report.mismatches()) {
            db.sql("""
                    insert into reconciliation_mismatches (statement_date, payment_id, kind, provider_amount, our_amount)
                    values (?, ?, ?, ?, ?)""")
                    .params(report.statementDate(), mismatch.paymentId(), mismatch.kind().name(),
                            mismatch.providerAmount(), mismatch.ourAmount())
                    .update();
        }
    }

    @Transactional(readOnly = true)
    Optional<Reconciliation> find(LocalDate date) {
        List<Mismatch> mismatches = db.sql("""
                select payment_id, kind, provider_amount, our_amount
                  from reconciliation_mismatches where statement_date = ? order by kind, payment_id""")
                .param(date)
                .query(Mismatch.class)
                .list();
        return db.sql("select * from reconciliations where statement_date = ?")
                .param(date)
                .query(Header.class)
                .optional()
                .map(h -> new Reconciliation(h.statementDate(), h.ranAt(), h.statementLines(), h.matched(),
                        h.settledLate(), mismatches));
    }
}
