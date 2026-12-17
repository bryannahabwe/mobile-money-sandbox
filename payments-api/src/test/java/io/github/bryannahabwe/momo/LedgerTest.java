package io.github.bryannahabwe.momo;

import static io.github.bryannahabwe.momo.payment.PaymentStatus.SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** The database protects the books by itself, even from code that bypasses the Ledger class. */
class LedgerTest extends IntegrationTest {

    @Autowired
    TransactionTemplate transaction;

    @Test
    void anUnbalancedEntryCannotBeCommitted() {
        UUID payment = settledCollection();

        assertThatThrownBy(() -> transaction.executeWithoutResult(_ -> {
            UUID entry = UUID.randomUUID();
            db.sql("insert into ledger_entries (entry_id, payment_id, type) values (?, ?, 'TEST')")
                    .params(entry, payment).update();
            db.sql("insert into ledger_lines values (?, 'PROVIDER_FLOAT', 'DEBIT', 100)").param(entry).update();
            db.sql("insert into ledger_lines values (?, 'MERCHANT_BALANCE', 'CREDIT', 99)").param(entry).update();
        })).hasStackTraceContaining("is not balanced");
    }

    @Test
    void ledgerLinesCannotBeEdited() {
        settledCollection();

        assertThatThrownBy(() -> db.sql("update ledger_lines set amount = 1").update())
                .hasStackTraceContaining("append-only");
        assertThatThrownBy(() -> db.sql("delete from ledger_lines").update())
                .hasStackTraceContaining("append-only");
    }

    private UUID settledCollection() {
        UUID id = idOf(collect(newKey(), NORMAL, 50_000));
        awaitStatus(id, SUCCEEDED);
        return id;
    }
}
