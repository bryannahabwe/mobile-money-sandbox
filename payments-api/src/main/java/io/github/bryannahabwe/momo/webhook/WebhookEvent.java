package io.github.bryannahabwe.momo.webhook;

import io.github.bryannahabwe.momo.provider.ProviderTransaction;

record WebhookEvent(String eventId, ProviderTransaction transaction) {
}
