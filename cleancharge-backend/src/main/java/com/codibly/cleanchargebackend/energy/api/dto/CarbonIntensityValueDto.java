package com.codibly.cleanchargebackend.energy.api.dto;

import java.math.BigDecimal;

public record CarbonIntensityValueDto(
        BigDecimal forecast,
        BigDecimal actual,
        String unit
) {}
