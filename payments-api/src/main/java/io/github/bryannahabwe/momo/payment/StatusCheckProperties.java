package io.github.bryannahabwe.momo.payment;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("momo.status-check")
record StatusCheckProperties(Duration firstAfter, Duration maxDelay, int batchSize, Duration notFoundAfter) {
}
