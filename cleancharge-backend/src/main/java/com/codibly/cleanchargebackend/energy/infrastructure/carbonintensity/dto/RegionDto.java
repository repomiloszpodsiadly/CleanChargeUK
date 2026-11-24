package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto;

import java.util.List;

public record RegionDto(
        int regionid,
        String dnoregion,
        String shortname,
        RegionalIntensityDto intensity,
        List<GenerationMixDto> generationmix
) {}
