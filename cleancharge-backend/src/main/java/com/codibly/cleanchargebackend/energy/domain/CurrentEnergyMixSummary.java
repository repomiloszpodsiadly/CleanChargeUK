package com.codibly.cleanchargebackend.energy.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

public record CurrentEnergyMixSummary(
        Instant at,
        EnergyDataStatus status,
        Map<FuelType, Double> fuelShare,
        Double cleanEnergyPercentage
) {
    public CurrentEnergyMixSummary {
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(status, "status");
        EnumMap<FuelType, Double> copy = new EnumMap<>(FuelType.class);
        copy.putAll(Objects.requireNonNull(fuelShare, "fuelShare"));
        fuelShare = Collections.unmodifiableMap(copy);
        if (status == EnergyDataStatus.UNAVAILABLE && (cleanEnergyPercentage != null || !fuelShare.isEmpty())) {
            throw new IllegalArgumentException("Unavailable current mix cannot contain percentages");
        }
        if (status == EnergyDataStatus.PARTIAL
                || (status == EnergyDataStatus.COMPLETE && (!hasFullMix(fuelShare) || cleanEnergyPercentage == null))) {
            throw new IllegalArgumentException("Current mix must be complete or unavailable");
        }
    }

    private static boolean hasFullMix(Map<FuelType, Double> mix) {
        return mix.keySet().containsAll(java.util.Set.of(FuelType.values()));
    }
}
