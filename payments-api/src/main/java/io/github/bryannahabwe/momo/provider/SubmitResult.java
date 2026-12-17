package io.github.bryannahabwe.momo.provider;

/** What we know after the single attempt to send a payment to the provider. */
public sealed interface SubmitResult {

    /** The provider has the payment and will tell us the outcome later. */
    record Accepted() implements SubmitResult {
    }

    /** The provider certainly did not act on the payment, so it is safe to fail it. */
    record NotProcessed(String reason) implements SubmitResult {
    }

    /** The money may or may not be moving. Only the provider can tell us, so we have to ask. */
    record Unknown(String cause) implements SubmitResult {
    }
}
