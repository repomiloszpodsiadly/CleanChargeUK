package com.codibly.cleanchargebackend.planner.domain;

import java.time.Instant;

public record ChargingWindow(
        int hours,
        WindowStatus status,
        Instant start,
        Instant end,
        Double averageCleanEnergyPercentage
) {
    public static ChargingWindow noWindow(int hours) {
        return new ChargingWindow(hours, WindowStatus.NO_WINDOW, null, null, null);
    }
}
