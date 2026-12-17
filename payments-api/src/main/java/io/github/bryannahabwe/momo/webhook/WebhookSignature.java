package io.github.bryannahabwe.momo.webhook;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** HMAC-SHA256 over "timestamp.body". Signing the timestamp stops an old webhook being replayed later. */
@Component
class WebhookSignature {

    private final SecretKeySpec key;
    private final Duration tolerance;

    WebhookSignature(WebhookProperties properties) {
        this.key = new SecretKeySpec(properties.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.tolerance = properties.tolerance();
    }

    boolean isValid(String timestamp, String signature, byte[] body) {
        try {
            Duration age = Duration.between(Instant.ofEpochSecond(Long.parseLong(timestamp)), Instant.now()).abs();
            // isEqual takes the same time wherever the first difference is.
            return age.compareTo(tolerance) <= 0
                    && MessageDigest.isEqual(expected(timestamp, body), HexFormat.of().parseHex(signature));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private byte[] expected(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
