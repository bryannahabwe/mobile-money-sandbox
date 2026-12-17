package io.github.bryannahabwe.momo.payment;

public class IdempotencyKeyReusedException extends RuntimeException {

    IdempotencyKeyReusedException() {
        super("This Idempotency-Key was already used for a different payment.");
    }
}
