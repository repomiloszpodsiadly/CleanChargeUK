package com.codibly.cleanchargebackend.energy.api.dto;

import java.util.List;

public record RegionalEnergyForecastDto(
        int regionId,
        ForecastMetricMetadataDto generation,
        ForecastMetricMetadataDto intensity,
        List<EnergyForecastValuesDto> slots
) {
    public RegionalEnergyForecastDto {
        slots = List.copyOf(slots);
    }
}
