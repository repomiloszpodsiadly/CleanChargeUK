package com.codibly.cleanchargebackend.energy.application.model;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;

import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Objects;

public record RegionDashboardSummary(
        CiRegion region,
        Map<FuelType, Double> currentMix,
        List<RegionChargingWindow> chargingWindows,
        List<RegionDailyMix> dailyMixes
) {
    public RegionDashboardSummary {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(currentMix, "currentMix");
        EnumMap<FuelType, Double> mixCopy = new EnumMap<>(FuelType.class);
        mixCopy.putAll(currentMix);
        currentMix = Collections.unmodifiableMap(mixCopy);
        chargingWindows = List.copyOf(chargingWindows);
        dailyMixes = List.copyOf(dailyMixes);
    }
}
