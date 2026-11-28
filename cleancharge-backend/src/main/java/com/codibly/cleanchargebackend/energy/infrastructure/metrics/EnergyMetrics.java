package com.codibly.cleanchargebackend.energy.infrastructure.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Bounded-cardinality metrics for provider, cache and forecast operations. */
@Component
public class EnergyMetrics {

    private final MeterRegistry registry;

    public EnergyMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    private EnergyMetrics() {
        this.registry = null;
    }

    public static EnergyMetrics noop() {
        return new EnergyMetrics();
    }

    public void recordProviderAttempt(String endpoint, String outcome, Duration duration) {
        if (registry == null) return;
        String boundedEndpoint = switch (endpoint) {
            case "national_generation", "national_intensity", "regional_generation",
                    "regional_intensity", "regional_batch" -> endpoint;
            default -> "other";
        };
        String boundedOutcome = switch (outcome) {
            case "success", "http_error", "transport_error", "client_error" -> outcome;
            default -> "other";
        };
        Counter.builder("cleancharge.provider.requests")
                .tag("endpoint", boundedEndpoint).tag("outcome", boundedOutcome).register(registry).increment();
        Timer.builder("cleancharge.provider.request.duration")
                .tag("endpoint", boundedEndpoint).tag("outcome", boundedOutcome)
                .register(registry).record(duration);
        if (!"success".equals(boundedOutcome)) {
            Counter.builder("cleancharge.provider.errors")
                    .tag("endpoint", boundedEndpoint).tag("outcome", boundedOutcome).register(registry).increment();
        }
    }

    public void recordCacheLookup(boolean hit) {
        increment("cleancharge.energy.cache.lookups", "result", hit ? "hit" : "miss");
    }

    public void recordCacheEviction() {
        increment("cleancharge.energy.cache.evictions", "result", "evicted");
    }

    public void recordSingleFlightJoin() {
        increment("cleancharge.energy.cache.singleflight", "result", "joined");
    }

    public void recordStaleResponse() {
        increment("cleancharge.energy.cache.stale.responses", "result", "served");
    }

    public void recordRejectedIntervals(String endpoint, int rejected) {
        if (registry == null || rejected <= 0) return;
        String boundedEndpoint = switch (endpoint) {
            case "national_generation", "national_intensity", "regional_generation",
                    "regional_intensity", "regional_batch" -> endpoint;
            default -> "other";
        };
        Counter.builder("cleancharge.provider.intervals.rejected")
                .tag("endpoint", boundedEndpoint).register(registry).increment(rejected);
    }

    public void recordForecastCoverage(String scope, String metric, double percentage) {
        if (registry == null || !Double.isFinite(percentage)) return;
        String boundedScope = "regional".equals(scope) ? "regional" : "national";
        String boundedMetric = "intensity".equals(metric) ? "intensity" : "generation";
        DistributionSummary.builder("cleancharge.forecast.coverage.percent")
                .baseUnit("percent").tag("scope", boundedScope).tag("metric", boundedMetric)
                .register(registry).record(percentage);
    }

    public Timer.Sample startApiTimer() {
        return registry == null ? null : Timer.start(registry);
    }

    public void stopApiTimer(Timer.Sample sample, String route, String outcome) {
        if (registry == null || sample == null) return;
        String boundedRoute = switch (route) {
            case "/api/v1/energy/daily", "/api/v1/energy/forecast", "/api/v1/energy/regions",
                    "/api/v1/energy/regions/forecast", "/api/v1/planner/optimal-window" -> route;
            default -> "other";
        };
        String boundedOutcome = switch (outcome) {
            case "success", "client_error", "server_error" -> outcome;
            default -> "other";
        };
        sample.stop(Timer.builder("cleancharge.api.request.duration")
                .tag("route", boundedRoute).tag("outcome", boundedOutcome).register(registry));
    }

    private void increment(String name, String tag, String value) {
        if (registry == null) return;
        Counter.builder(name).tag(tag, value).register(registry).increment();
    }
}
