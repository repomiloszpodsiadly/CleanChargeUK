package com.codibly.cleanchargebackend.energy.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record EnergyDailySnapshot(
        EnergyDataSource source,
        Instant asOf,
        Integer regionId,
        CurrentEnergyMixSummary current,
        List<DailyEnergyMixSummary> days,
        ForecastFreshness freshness,
        EnergyMetricProvenance generationProvenance,
        EnergyMetricProvenance intensityProvenance
) {
    public EnergyDailySnapshot(EnergyDataSource source, Instant asOf, Integer regionId,
                               CurrentEnergyMixSummary current, List<DailyEnergyMixSummary> days) {
        this(source, asOf, regionId, current, days, null, null, null);
    }

    public EnergyDailySnapshot {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(asOf, "asOf");
        Objects.requireNonNull(current, "current");
        days = List.copyOf(days);
        if (days.size() != 3) {
            throw new IllegalArgumentException("Daily snapshot must contain exactly three dates");
        }
    }
}
