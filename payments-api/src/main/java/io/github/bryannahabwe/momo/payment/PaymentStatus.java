package io.github.bryannahabwe.momo.payment;

public enum PaymentStatus {
    /** Sent, about to be sent, or sent with no answer. All three are resolved by asking the provider. */
    PENDING,
    SUCCEEDED,
    FAILED
}
