package com.codibly.cleanchargebackend.planner.domain;

import java.time.OffsetDateTime;

public record ChargingWindow(
        int hours,
        OffsetDateTime start,
        OffsetDateTime end,
        double averageCleanEnergyPercentage
) {}
