package com.codibly.cleanchargebackend.energy.domain;

import java.time.LocalDate;
import java.util.Map;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Objects;

public record DailyEnergyMixSummary(
        LocalDate date,
        RegionScope region,
        Map<FuelType, Double> averageFuelShare,
        double cleanEnergyPercentage
) {
    public DailyEnergyMixSummary {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(averageFuelShare, "averageFuelShare");
        EnumMap<FuelType, Double> copy = new EnumMap<>(FuelType.class);
        copy.putAll(averageFuelShare);
        averageFuelShare = Collections.unmodifiableMap(copy);
    }
}
