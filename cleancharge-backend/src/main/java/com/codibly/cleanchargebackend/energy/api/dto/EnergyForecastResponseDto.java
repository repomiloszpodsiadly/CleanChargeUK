package com.codibly.cleanchargebackend.energy.api.dto;

import java.time.Instant;
import java.util.List;

public record EnergyForecastResponseDto(
        Integer regionId,
        String source,
        Instant asOf,
        Instant from,
        Instant to,
        int intervalMinutes,
        ForecastMetricMetadataDto generation,
        ForecastMetricMetadataDto intensity,
        List<EnergyForecastSlotDto> slots
) {
    public EnergyForecastResponseDto {
        slots = List.copyOf(slots);
    }
}
