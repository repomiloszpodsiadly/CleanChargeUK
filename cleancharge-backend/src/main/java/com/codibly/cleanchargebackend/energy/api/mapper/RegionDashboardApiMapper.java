package com.codibly.cleanchargebackend.energy.api.mapper;

import com.codibly.cleanchargebackend.energy.api.dto.ChargingWindowOptionDto;
import com.codibly.cleanchargebackend.energy.api.dto.DailyEnergyMixDto;
import com.codibly.cleanchargebackend.energy.api.dto.FuelShareDto;
import com.codibly.cleanchargebackend.energy.api.dto.RegionDashboardSummaryDto;
import com.codibly.cleanchargebackend.energy.application.model.RegionDashboardSummary;
import com.codibly.cleanchargebackend.energy.domain.FuelType;

import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class RegionDashboardApiMapper {

    private RegionDashboardApiMapper() {}

    public static RegionDashboardSummaryDto toResponse(RegionDashboardSummary summary) {
        List<FuelShareDto> currentMix = toFuelShares(summary.currentMix());
        List<ChargingWindowOptionDto> windows = summary.chargingWindows().stream()
                .map(window -> new ChargingWindowOptionDto(
                        window.hours(), window.start(), window.end(), window.averageCleanEnergyPercentage()
                ))
                .toList();
        List<DailyEnergyMixDto> dailyMixes = summary.dailyMixes().stream()
                .map(day -> new DailyEnergyMixDto(
                        day.date(), day.cleanEnergyPercentage(), toFuelShares(day.averageFuelShare())
                ))
                .toList();

        return new RegionDashboardSummaryDto(
                summary.region().getId(),
                summary.region().getShortName(),
                currentMix,
                windows,
                dailyMixes
        );
    }

    private static List<FuelShareDto> toFuelShares(Map<FuelType, Double> shares) {
        return shares.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new FuelShareDto(
                        entry.getKey().name().toLowerCase(Locale.ROOT),
                        entry.getValue()
                ))
                .toList();
    }
}
