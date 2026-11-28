package com.codibly.cleanchargebackend.energy.infrastructure.metrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class EnergyMetricsTest {

    @Test
    void recordsProviderErrorsAndApiLatencyWithBoundedTags() {
        var registry = new SimpleMeterRegistry();
        var metrics = new EnergyMetrics(registry);

        metrics.recordProviderAttempt("regional_generation", "http_error", Duration.ofMillis(12));
        metrics.recordRejectedIntervals("regional_batch", 2);
        metrics.recordForecastCoverage("regional", "intensity", 75.0);
        var apiTimer = metrics.startApiTimer();
        metrics.stopApiTimer(apiTimer, "/api/v1/energy/forecast", "server_error");

        assertThat(registry.get("cleancharge.provider.errors").tag("endpoint", "regional_generation")
                .tag("outcome", "http_error").counter().count()).isEqualTo(1);
        assertThat(registry.get("cleancharge.provider.request.duration").tag("endpoint", "regional_generation")
                .tag("outcome", "http_error").timer().count()).isEqualTo(1);
        assertThat(registry.get("cleancharge.provider.intervals.rejected").tag("endpoint", "regional_batch")
                .counter().count()).isEqualTo(2);
        assertThat(registry.get("cleancharge.forecast.coverage.percent").tag("scope", "regional")
                .tag("metric", "intensity").summary().max()).isEqualTo(75.0);
        assertThat(registry.get("cleancharge.api.request.duration").tag("route", "/api/v1/energy/forecast")
                .tag("outcome", "server_error").timer().count()).isEqualTo(1);

        metrics.recordProviderAttempt("region-6-2026-11-27", "secret-response", Duration.ZERO);
        assertThat(registry.get("cleancharge.provider.requests").tag("endpoint", "other")
                .tag("outcome", "other").counter().count()).isEqualTo(1);
    }
}
