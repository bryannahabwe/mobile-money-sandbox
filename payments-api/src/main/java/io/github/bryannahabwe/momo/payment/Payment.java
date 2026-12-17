package io.github.bryannahabwe.momo.payment;

import java.time.Instant;
import java.util.UUID;

/** {@code amount} is in the currency's smallest unit. The shilling has no subunit in use, so 5000 is UGX 5,000. */
public record Payment(UUID id, Direction direction, String phoneNumber, long amount, String currency,
                      String reference, PaymentStatus status, String failureReason, Instant createdAt,
                      Instant providerCompletedAt) {

    boolean matches(Direction otherDirection, PaymentRequest request) {
        return direction == otherDirection
                && phoneNumber.equals(request.phoneNumber())
                && amount == request.amount()
                && currency.equals(request.currency())
                && reference.equals(request.reference());
    }
}
