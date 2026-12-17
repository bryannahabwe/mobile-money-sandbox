package io.github.bryannahabwe.momo.payment;

import java.util.UUID;

public class PaymentNotFoundException extends RuntimeException {

    PaymentNotFoundException(UUID id) {
        super("No payment " + id);
    }
}
