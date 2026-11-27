package com.codibly.cleanchargebackend.planner.domain;

import com.codibly.cleanchargebackend.energy.domain.EnergyMetricProvenance;
import com.codibly.cleanchargebackend.energy.domain.ForecastFreshness;

import java.time.Instant;

public record OptimalChargingWindow(
        Integer regionId,
        String region,
        Instant asOf,
        int hours,
        WindowStatus status,
        Instant start,
        Instant end,
        Double averageCleanEnergyPercentage,
        ForecastCoverage coverage,
        ForecastFreshness freshness,
        EnergyMetricProvenance generationProvenance,
        EnergyMetricProvenance intensityProvenance
) {
    public OptimalChargingWindow(Integer regionId, String region, Instant asOf, int hours, WindowStatus status,
                                 Instant start, Instant end, Double averageCleanEnergyPercentage,
                                 ForecastCoverage coverage) {
        this(regionId, region, asOf, hours, status, start, end, averageCleanEnergyPercentage, coverage,
                null, null, null);
    }
}
