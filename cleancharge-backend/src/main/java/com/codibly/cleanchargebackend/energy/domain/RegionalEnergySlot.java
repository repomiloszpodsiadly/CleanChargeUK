package com.codibly.cleanchargebackend.energy.domain;

import java.time.Instant;
import java.util.Objects;

public record RegionalEnergySlot(
        int regionId,
        Instant from,
        Instant to,
        GenerationSlot generation,
        CarbonIntensitySlot carbonIntensity
) {
    public RegionalEnergySlot {
        if (regionId < 1 || regionId > 14) {
            throw new IllegalArgumentException("Regional energy slot must identify a DNO region");
        }
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        GenerationSlotPolicy.validateInterval(from, to);
        if (generation == null && carbonIntensity == null) {
            throw new IllegalArgumentException("Regional energy slot must contain at least one valid metric");
        }
        if (generation != null && (!generation.from().toInstant().equals(from)
                || !generation.to().toInstant().equals(to))) {
            throw new IllegalArgumentException("Regional generation interval must match its energy slot");
        }
        if (carbonIntensity != null && (!carbonIntensity.from().equals(from)
                || !carbonIntensity.to().equals(to))) {
            throw new IllegalArgumentException("Regional intensity interval must match its energy slot");
        }
    }
}
