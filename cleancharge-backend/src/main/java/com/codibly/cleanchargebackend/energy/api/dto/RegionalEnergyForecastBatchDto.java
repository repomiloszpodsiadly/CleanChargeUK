package com.codibly.cleanchargebackend.energy.api.dto;

import java.time.Instant;
import java.util.List;

public record RegionalEnergyForecastBatchDto(
        String source,
        Instant asOf,
        Instant from,
        Instant to,
        int intervalMinutes,
        List<Instant> timeline,
        List<RegionalEnergyForecastDto> regions
) {
    public RegionalEnergyForecastBatchDto {
        timeline = List.copyOf(timeline);
        regions = List.copyOf(regions);
    }
}
