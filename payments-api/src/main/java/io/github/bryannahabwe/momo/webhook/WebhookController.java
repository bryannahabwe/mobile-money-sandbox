package io.github.bryannahabwe.momo.webhook;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@RestController
@Tag(name = "Webhooks")
class WebhookController {

    private final WebhookSignature signature;
    private final WebhookHandler handler;
    private final JsonMapper json;

    WebhookController(WebhookSignature signature, WebhookHandler handler, JsonMapper json) {
        this.signature = signature;
        this.handler = handler;
        this.json = json;
    }

    /** Takes the raw bytes, because the signature covers exactly what was sent, not our parsed version of it. */
    @PostMapping("/webhooks/provider")
    @Operation(summary = "Called by the provider when a payment changes")
    ResponseEntity<Void> receive(@RequestHeader("X-Webhook-Timestamp") String timestamp,
                                 @RequestHeader("X-Webhook-Signature") String sent,
                                 @RequestBody byte[] body) {
        if (!signature.isValid(timestamp, sent, body)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        handler.handle(json.readValue(body, WebhookEvent.class));
        return ResponseEntity.noContent().build();
    }
}
