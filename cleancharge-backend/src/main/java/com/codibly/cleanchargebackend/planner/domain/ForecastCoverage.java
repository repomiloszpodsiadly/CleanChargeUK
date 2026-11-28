package com.codibly.cleanchargebackend.planner.domain;

import com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus;

import java.util.Objects;

/** Coverage of the eligible full half-hour slots inside the planner's rolling horizon. */
public record ForecastCoverage(
        int expectedSlots,
        int validSlots,
        double coveragePercentage,
        EnergyDataStatus status
) {
    public ForecastCoverage {
        Objects.requireNonNull(status, "status");
        if (expectedSlots <= 0 || validSlots < 0 || validSlots > expectedSlots
                || !Double.isFinite(coveragePercentage)
                || Double.compare(coveragePercentage, validSlots * 100.0 / expectedSlots) != 0
                || status != statusFor(expectedSlots, validSlots)) {
            throw new IllegalArgumentException("Invalid planner forecast coverage");
        }
    }

    public static ForecastCoverage of(int expectedSlots, int validSlots) {
        if (expectedSlots <= 0 || validSlots < 0 || validSlots > expectedSlots) {
            throw new IllegalArgumentException("Invalid planner forecast slot counts");
        }
        return new ForecastCoverage(expectedSlots, validSlots, validSlots * 100.0 / expectedSlots,
                statusFor(expectedSlots, validSlots));
    }

    private static EnergyDataStatus statusFor(int expectedSlots, int validSlots) {
        return validSlots == 0 ? EnergyDataStatus.UNAVAILABLE
                : validSlots == expectedSlots ? EnergyDataStatus.COMPLETE : EnergyDataStatus.PARTIAL;
    }
}
