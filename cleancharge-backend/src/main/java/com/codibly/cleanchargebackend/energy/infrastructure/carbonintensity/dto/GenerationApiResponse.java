package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto;

import java.util.List;

public record GenerationApiResponse(
        List<GenerationIntervalDto> data
) {}
