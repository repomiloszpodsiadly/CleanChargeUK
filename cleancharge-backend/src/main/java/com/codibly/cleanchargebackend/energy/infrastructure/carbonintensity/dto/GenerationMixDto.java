package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto;

public record GenerationMixDto(
        String fuel,
        Double perc
) {}
