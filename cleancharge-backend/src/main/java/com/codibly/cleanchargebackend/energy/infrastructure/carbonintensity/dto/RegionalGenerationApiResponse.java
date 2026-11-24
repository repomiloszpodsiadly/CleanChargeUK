package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto;

import java.util.List;

public record RegionalGenerationApiResponse(
        List<RegionalIntervalDto> data
) {}