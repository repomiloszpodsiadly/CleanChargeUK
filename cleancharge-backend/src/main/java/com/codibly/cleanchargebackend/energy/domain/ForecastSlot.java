package com.codibly.cleanchargebackend.energy.domain;

import java.time.Instant;
import java.util.Objects;

/** One UTC half-hour axis point; either independently sourced metric can be absent. */
public record ForecastSlot(
        Instant from,
        Instant to,
        GenerationSlot generation,
        CarbonIntensitySlot carbonIntensity
) {
    public ForecastSlot {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        GenerationSlotPolicy.validateInterval(from, to);
        if (generation == null && carbonIntensity == null) {
            throw new IllegalArgumentException("Forecast slot must contain at least one metric");
        }
        if (generation != null && (!generation.from().toInstant().equals(from)
                || !generation.to().toInstant().equals(to))) {
            throw new IllegalArgumentException("Generation must use the forecast slot's UTC interval");
        }
        if (generation != null) GenerationSlotPolicy.validate(generation);
        if (carbonIntensity != null && (!carbonIntensity.from().equals(from) || !carbonIntensity.to().equals(to))) {
            throw new IllegalArgumentException("Carbon intensity must use the forecast slot's UTC interval");
        }
    }
}
