package com.codibly.cleanchargebackend.planner.api.dto;

import com.codibly.cleanchargebackend.planner.domain.WindowStatus;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus;
import java.time.Instant;

public record OptimalChargingWindowResponseDto(
        String source,
        String region,
        Integer regionId,
        Instant asOf,
        int hours,
        WindowStatus status,
        Instant start,
        Instant end,
        Double averageCleanEnergyPercentage,
        int expectedSlots,
        int validSlots,
        double coveragePercentage,
        EnergyDataStatus coverageStatus
) {}
