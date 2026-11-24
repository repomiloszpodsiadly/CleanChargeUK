package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CarbonApiPropertiesTest {

    @Test
    @DisplayName("Carbon API properties reject URLs with embedded credentials")
    void rejectsCredentialsInBaseUrl() {
        assertThatThrownBy(() -> new CarbonApiProperties(
                URI.create("https://user:password@example.test"), Duration.ofSeconds(2), Duration.ofSeconds(5)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("without embedded credentials");
    }

    @Test
    @DisplayName("Carbon API properties require positive timeouts")
    void rejectsNonPositiveTimeouts() {
        assertThatThrownBy(() -> new CarbonApiProperties(
                URI.create("https://example.test"), Duration.ZERO, Duration.ofSeconds(5)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeouts must be greater than zero");
    }
}
