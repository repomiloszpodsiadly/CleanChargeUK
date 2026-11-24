package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto;

public record RegionalIntensityDto(
        Integer forecast,
        Integer actual,
        String index
) {}
