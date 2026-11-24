package com.codibly.cleanchargebackend.energy.application.model;

import java.time.OffsetDateTime;

public record RegionChargingWindow(
        int hours,
        OffsetDateTime start,
        OffsetDateTime end,
        double averageCleanEnergyPercentage
) {}
