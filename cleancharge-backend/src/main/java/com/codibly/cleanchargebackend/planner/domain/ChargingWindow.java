package com.codibly.cleanchargebackend.planner.domain;

import java.time.Instant;

public record ChargingWindow(
        int hours,
        WindowStatus status,
        Instant start,
        Instant end,
        Double averageCleanEnergyPercentage,
        ForecastCoverage coverage
) {
    public static ChargingWindow noWindow(int hours, ForecastCoverage coverage) {
        return new ChargingWindow(hours, WindowStatus.NO_WINDOW, null, null, null, coverage);
    }
}
