package com.codibly.cleanchargebackend.planner.api.dto;

import java.time.OffsetDateTime;

public record OptimalChargingWindowResponseDto(
        String region,
        OffsetDateTime start,
        OffsetDateTime end,
        double averageCleanEnergyPercentage
) {}
