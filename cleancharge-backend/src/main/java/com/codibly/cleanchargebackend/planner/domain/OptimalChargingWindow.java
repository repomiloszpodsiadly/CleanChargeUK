package com.codibly.cleanchargebackend.planner.domain;

import com.codibly.cleanchargebackend.energy.domain.RegionScope;

import java.time.OffsetDateTime;

public record OptimalChargingWindow(
        RegionScope region,
        OffsetDateTime start,
        OffsetDateTime end,
        double averageCleanEnergyPercentage
) {}
