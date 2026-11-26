package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto;

import java.util.List;

public record GenerationIntervalDto(
        String from,
        String to,
        List<GenerationMixDto> generationmix
) {}
