package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

@ConfigurationProperties(prefix = "cleancharge.carbon-api")
public record CarbonApiProperties(
        URI baseUrl,
        Duration connectTimeout,
        Duration readTimeout
) {
    public CarbonApiProperties {
        Objects.requireNonNull(baseUrl, "cleancharge.carbon-api.base-url is required");
        Objects.requireNonNull(connectTimeout, "cleancharge.carbon-api.connect-timeout is required");
        Objects.requireNonNull(readTimeout, "cleancharge.carbon-api.read-timeout is required");

        String scheme = baseUrl.getScheme();
        if (!baseUrl.isAbsolute() || scheme == null
                || !(scheme.toLowerCase(Locale.ROOT).equals("http") || scheme.toLowerCase(Locale.ROOT).equals("https"))
                || baseUrl.getHost() == null || baseUrl.getUserInfo() != null) {
            throw new IllegalArgumentException("cleancharge.carbon-api.base-url must be an HTTP(S) URL without embedded credentials");
        }
        if (connectTimeout.isZero() || connectTimeout.isNegative()
                || readTimeout.isZero() || readTimeout.isNegative()) {
            throw new IllegalArgumentException("Carbon API timeouts must be greater than zero");
        }
    }
}
