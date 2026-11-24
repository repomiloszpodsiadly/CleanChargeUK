package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto;

import java.util.List;

public record RegionalIntervalDto(
        String from,
        String to,
        List<RegionDto> regions
) {}
