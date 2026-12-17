package io.github.bryannahabwe.momo.simulator;

import java.time.Instant;

/** A transaction as the provider reports it. {@code completedAt} is null while it is PENDING. */
public record Transaction(String reference, String type, String phoneNumber, long amount, String currency,
                          String status, String reason, Instant completedAt) {

    Transaction complete(String newStatus, String newReason) {
        return new Transaction(reference, type, phoneNumber, amount, currency, newStatus, newReason, Instant.now());
    }

    Transaction withAmount(long newAmount) {
        return new Transaction(reference, type, phoneNumber, newAmount, currency, status, reason, completedAt);
    }
}
