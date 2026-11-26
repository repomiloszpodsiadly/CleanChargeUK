package com.codibly.cleanchargebackend.planner.domain;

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
        ForecastCoverage coverage
) {}
