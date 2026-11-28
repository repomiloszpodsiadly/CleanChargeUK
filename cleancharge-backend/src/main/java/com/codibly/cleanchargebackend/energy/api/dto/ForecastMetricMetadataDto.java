package com.codibly.cleanchargebackend.energy.api.dto;

import com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus;
import com.codibly.cleanchargebackend.energy.domain.ForecastFreshness;

import java.time.Instant;

public record ForecastMetricMetadataDto(
        int expectedSlots,
        int validSlots,
        double coveragePercentage,
        EnergyDataStatus status,
        Instant fetchedAt,
        Instant publishedAt,
        ForecastFreshness freshness
) {}
