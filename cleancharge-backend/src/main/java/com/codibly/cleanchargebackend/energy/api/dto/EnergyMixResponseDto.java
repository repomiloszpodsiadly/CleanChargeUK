package com.codibly.cleanchargebackend.energy.api.dto;

import java.util.List;
import java.time.Instant;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus;
import com.codibly.cleanchargebackend.energy.domain.ForecastFreshness;

public record EnergyMixResponseDto(
        String source,
        Instant asOf,
        Integer regionId,
        EnergyDataStatus currentStatus,
        List<com.codibly.cleanchargebackend.shared.api.dto.FuelShareDto> currentMix,
        Double currentCleanEnergyPercentage,
        List<EnergyMixDayDto> days,
        ForecastFreshness freshness,
        MetricProvenanceDto generationProvenance,
        MetricProvenanceDto intensityProvenance
) {}
