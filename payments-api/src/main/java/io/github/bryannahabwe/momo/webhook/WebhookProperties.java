package io.github.bryannahabwe.momo.webhook;

import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("momo.webhook")
record WebhookProperties(@NotBlank String secret, Duration tolerance) {
}
