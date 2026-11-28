package com.codibly.cleanchargebackend.planner.api.dto;

import com.codibly.cleanchargebackend.planner.domain.WindowStatus;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus;
import com.codibly.cleanchargebackend.energy.domain.ForecastFreshness;
import com.codibly.cleanchargebackend.energy.api.dto.MetricProvenanceDto;
import java.time.Instant;

public record OptimalChargingWindowResponseDto(
        String source,
        String region,
        Integer regionId,
        Instant asOf,
        int hours,
        WindowStatus status,
        Instant start,
        Instant end,
        Double averageCleanEnergyPercentage,
        int expectedSlots,
        int validSlots,
        double coveragePercentage,
        EnergyDataStatus coverageStatus,
        ForecastFreshness freshness,
        MetricProvenanceDto generationProvenance,
        MetricProvenanceDto intensityProvenance
) {}
