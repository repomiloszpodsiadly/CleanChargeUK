package com.codibly.cleanchargebackend.energy.domain;

import java.time.Instant;
import java.util.Objects;

/** Provider times for one independently loaded metric. */
public record EnergyMetricProvenance(Instant fetchedAt, Instant publishedAt) {
    public EnergyMetricProvenance {
        Objects.requireNonNull(fetchedAt, "fetchedAt");
    }
}
