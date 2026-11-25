package com.codibly.cleanchargebackend.energy.domain;

import java.time.OffsetDateTime;
import java.time.Duration;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

public record GenerationSlot(
        OffsetDateTime from,
        OffsetDateTime to,
        Map<FuelType, Double> fuelShare
) {
    private static final long HALF_HOUR_SECONDS = Duration.ofMinutes(30).toSeconds();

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

    public boolean isValidHalfHourMix() {
        var start = from.toInstant();
        var end = to.toInstant();
        if (end.getEpochSecond() - start.getEpochSecond() != HALF_HOUR_SECONDS
                || start.getNano() != 0 || Math.floorMod(start.getEpochSecond(), HALF_HOUR_SECONDS) != 0
                || !hasCompleteFuelMix()) return false;
        double total = 0.0;
        for (Double share : fuelShare.values()) {
            if (share == null || !Double.isFinite(share) || share < 0.0 || share > 100.0) return false;
            total += share;
        }
        return total >= 98.8 && total <= 101.2;
    }

    public double cleanEnergyPercentage() {
        return fuelShare.entrySet().stream()
                .filter(entry -> entry.getKey().isClean())
                .mapToDouble(Map.Entry::getValue)
                .sum();
    }
}
