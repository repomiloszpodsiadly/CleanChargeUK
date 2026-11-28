package com.codibly.cleanchargebackend.energy.api.dto;

public record EnergyForecastValuesDto(
        Double cleanEnergyPercentage,
        CarbonIntensityValueDto carbonIntensity
) {}
