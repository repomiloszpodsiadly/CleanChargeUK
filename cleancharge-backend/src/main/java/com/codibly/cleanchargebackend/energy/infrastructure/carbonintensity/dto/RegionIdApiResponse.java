package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.util.List;

public record RegionIdApiResponse(
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        List<RegionIdItemDto> data
) {}
