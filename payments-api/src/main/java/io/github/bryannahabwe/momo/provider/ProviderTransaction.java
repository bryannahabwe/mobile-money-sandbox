package io.github.bryannahabwe.momo.provider;

import io.github.bryannahabwe.momo.payment.PaymentStatus;
import java.time.Instant;

/** What the provider says about a transaction, in a webhook, a status lookup or a statement. */
public record ProviderTransaction(String reference, PaymentStatus status, long amount, String currency,
                                  String reason, Instant completedAt) {
}
