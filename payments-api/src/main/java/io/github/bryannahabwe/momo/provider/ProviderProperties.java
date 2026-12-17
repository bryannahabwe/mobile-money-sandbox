package io.github.bryannahabwe.momo.provider;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("momo.provider")
record ProviderProperties(URI url, Duration connectTimeout, Duration readTimeout) {
}
