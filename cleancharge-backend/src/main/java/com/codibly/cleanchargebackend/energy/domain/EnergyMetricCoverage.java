package com.codibly.cleanchargebackend.energy.domain;

import java.util.Objects;

/** Coverage is metric-specific; an absent metric is not a measured zero. */
public record EnergyMetricCoverage(
        int expectedSlots,
        int validSlots,
        double coveragePercentage,
        EnergyDataStatus status
) {
    public EnergyMetricCoverage {
        Objects.requireNonNull(status, "status");
        if (expectedSlots <= 0 || validSlots < 0 || validSlots > expectedSlots
                || !Double.isFinite(coveragePercentage)
                || Double.compare(coveragePercentage, validSlots * 100.0 / expectedSlots) != 0
                || status != statusFor(expectedSlots, validSlots)) {
            throw new IllegalArgumentException("Invalid energy metric coverage");
        }
    }

    public static EnergyMetricCoverage of(int expectedSlots, int validSlots) {
        if (expectedSlots <= 0 || validSlots < 0 || validSlots > expectedSlots) {
            throw new IllegalArgumentException("Invalid energy metric coverage counts");
        }
        return new EnergyMetricCoverage(expectedSlots, validSlots, validSlots * 100.0 / expectedSlots,
                statusFor(expectedSlots, validSlots));
    }

    private static EnergyDataStatus statusFor(int expectedSlots, int validSlots) {
        return validSlots == 0 ? EnergyDataStatus.UNAVAILABLE
                : validSlots == expectedSlots ? EnergyDataStatus.COMPLETE : EnergyDataStatus.PARTIAL;
    }
}
