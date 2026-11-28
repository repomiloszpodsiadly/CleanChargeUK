package com.codibly.cleanchargebackend.energy.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record CarbonIntensitySlot(
        Instant from,
        Instant to,
        BigDecimal forecast,
        BigDecimal actual
) {
    public CarbonIntensitySlot {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        GenerationSlotPolicy.validateInterval(from, to);
        if (forecast == null && actual == null) {
            throw new IllegalArgumentException("Carbon intensity must contain a forecast or actual value");
        }
        if ((forecast != null && forecast.signum() < 0) || (actual != null && actual.signum() < 0)) {
            throw new IllegalArgumentException("Carbon intensity values must be nonnegative");
        }
    }
}
