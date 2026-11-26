package com.codibly.cleanchargebackend.energy.domain;

import java.time.LocalDate;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

public record DailyEnergyMixSummary(
        LocalDate date,
        int expectedSlots,
        int validSlots,
        double coveragePercentage,
        EnergyDataStatus status,
        Map<FuelType, Double> averageFuelShare,
        Double cleanEnergyPercentage
) {
    public DailyEnergyMixSummary {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(status, "status");
        EnumMap<FuelType, Double> copy = new EnumMap<>(FuelType.class);
        copy.putAll(Objects.requireNonNull(averageFuelShare, "averageFuelShare"));
        averageFuelShare = Collections.unmodifiableMap(copy);
        if (expectedSlots <= 0 || validSlots < 0 || validSlots > expectedSlots
                || !Double.isFinite(coveragePercentage) || coveragePercentage < 0 || coveragePercentage > 100.0
                || (status == EnergyDataStatus.COMPLETE && validSlots != expectedSlots)
                || (status == EnergyDataStatus.PARTIAL && (validSlots == 0 || validSlots == expectedSlots))
                || (status == EnergyDataStatus.UNAVAILABLE && (validSlots != 0 || cleanEnergyPercentage != null || !averageFuelShare.isEmpty()))
                || (status != EnergyDataStatus.UNAVAILABLE && cleanEnergyPercentage == null)) {
            throw new IllegalArgumentException("Invalid daily energy mix summary");
        }
    }
}
