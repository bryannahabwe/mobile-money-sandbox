package io.github.bryannahabwe.momo.reconciliation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** The result of comparing one day of the provider's statement with our ledger. */
public record Reconciliation(LocalDate statementDate, Instant ranAt, int statementLines, int matched,
                             int settledLate, List<Mismatch> mismatches) {

    public enum Kind {
        /** The provider has a transaction we never asked for. */
        UNKNOWN_PAYMENT,
        /** The provider moved the money, but our payment failed, so it is not in the ledger. */
        NOT_IN_LEDGER,
        /** Both sides have it, with different amounts. */
        AMOUNT_DIFFERS,
        /** The ledger says money moved, but it is not on the statement. */
        NOT_ON_STATEMENT
    }

    public record Mismatch(String paymentId, Kind kind, Long providerAmount, Long ourAmount) {
    }
}
