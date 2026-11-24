package com.codibly.cleanchargebackend.energy.application.model;

import com.codibly.cleanchargebackend.energy.domain.FuelType;

import java.time.LocalDate;
import java.util.Map;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Objects;

public record RegionDailyMix(
        LocalDate date,
        double cleanEnergyPercentage,
        Map<FuelType, Double> averageFuelShare
) {
    public RegionDailyMix {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(averageFuelShare, "averageFuelShare");
        EnumMap<FuelType, Double> copy = new EnumMap<>(FuelType.class);
        copy.putAll(averageFuelShare);
        averageFuelShare = Collections.unmodifiableMap(copy);
    }
}
