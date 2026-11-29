package com.codibly.cleanchargebackend.energy.domain;

import java.time.OffsetDateTime;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

public record GenerationSlot(
        OffsetDateTime from,
        OffsetDateTime to,
        Map<FuelType, Double> fuelShare
) {
    public GenerationSlot {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(fuelShare, "fuelShare");
        EnumMap<FuelType, Double> copy = new EnumMap<>(FuelType.class);
        copy.putAll(fuelShare);
        fuelShare = Collections.unmodifiableMap(copy);
    }

    public boolean hasCompleteFuelMix() {
        return fuelShare.keySet().containsAll(java.util.Set.of(FuelType.values()));
    }

    public double cleanEnergyPercentage() {
        return cleanEnergyShare().doubleValue();
    }

    public BigDecimal cleanEnergyShare() {
        return uncappedCleanEnergyShare().min(BigDecimal.valueOf(100));
    }

    BigDecimal uncappedCleanEnergyShare() {
        return fuelShare.entrySet().stream()
                .filter(entry -> entry.getKey().isClean())
                .map(entry -> BigDecimal.valueOf(entry.getValue()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
