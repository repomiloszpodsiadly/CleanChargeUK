package com.codibly.cleanchargebackend.energy.infrastructure.cache;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConfigurationProperties(prefix = "cleancharge.energy-cache")
public class EnergyForecastCacheProperties {

    private Duration freshTtl = Duration.ofMinutes(5);
    private Duration maximumStaleAge = Duration.ofMinutes(60);
    private Duration logicalLoadTimeout = Duration.ofSeconds(15);
    private long maximumEntries = 64;
    private int maximumConcurrentLoads = 4;
    private int maximumInFlightKeys = 64;

    public Duration getFreshTtl() { return freshTtl; }
    public void setFreshTtl(Duration freshTtl) { this.freshTtl = freshTtl; }
    public Duration getMaximumStaleAge() { return maximumStaleAge; }
    public void setMaximumStaleAge(Duration maximumStaleAge) { this.maximumStaleAge = maximumStaleAge; }
    public Duration getLogicalLoadTimeout() { return logicalLoadTimeout; }
    public void setLogicalLoadTimeout(Duration logicalLoadTimeout) { this.logicalLoadTimeout = logicalLoadTimeout; }
    public long getMaximumEntries() { return maximumEntries; }
    public void setMaximumEntries(long maximumEntries) { this.maximumEntries = maximumEntries; }
    public int getMaximumConcurrentLoads() { return maximumConcurrentLoads; }
    public void setMaximumConcurrentLoads(int maximumConcurrentLoads) { this.maximumConcurrentLoads = maximumConcurrentLoads; }
    public int getMaximumInFlightKeys() { return maximumInFlightKeys; }
    public void setMaximumInFlightKeys(int maximumInFlightKeys) { this.maximumInFlightKeys = maximumInFlightKeys; }
}
