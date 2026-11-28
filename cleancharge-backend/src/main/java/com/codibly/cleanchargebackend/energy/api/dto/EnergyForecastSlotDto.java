package com.codibly.cleanchargebackend.energy.api.dto;

import java.time.Instant;

public record EnergyForecastSlotDto(
        Instant from,
        Instant to,
        Double cleanEnergyPercentage,
        CarbonIntensityValueDto carbonIntensity
) {}
