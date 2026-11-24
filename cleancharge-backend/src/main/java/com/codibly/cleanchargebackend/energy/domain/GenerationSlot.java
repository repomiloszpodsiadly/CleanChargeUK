package com.codibly.cleanchargebackend.energy.domain;

import java.time.OffsetDateTime;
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
}
