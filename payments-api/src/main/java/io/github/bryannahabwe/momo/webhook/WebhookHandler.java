package io.github.bryannahabwe.momo.webhook;

import io.github.bryannahabwe.momo.payment.Settlement;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class WebhookHandler {

    private final JdbcClient db;
    private final Settlement settlement;

    WebhookHandler(JdbcClient db, Settlement settlement) {
        this.db = db;
        this.settlement = settlement;
    }

    /**
     * Remembers the event and applies it in one transaction. If applying it fails, the event is forgotten
     * too, the provider gets a 500, and its redelivery is treated as new.
     */
    @Transactional
    void handle(WebhookEvent event) {
        UUID paymentId = UUID.fromString(event.transaction().reference());
        boolean firstDelivery = db.sql("""
                insert into webhook_events (event_id, payment_id, status) values (?, ?, ?)
                on conflict do nothing""")
                .params(event.eventId(), paymentId, event.transaction().status().name())
                .update() == 1;
        if (firstDelivery) {
            settlement.apply(paymentId, event.transaction(), "WEBHOOK");
        }
    }
}
