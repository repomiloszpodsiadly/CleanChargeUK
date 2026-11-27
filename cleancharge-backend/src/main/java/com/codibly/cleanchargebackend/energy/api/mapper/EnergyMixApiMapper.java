package com.codibly.cleanchargebackend.energy.api.mapper;

import com.codibly.cleanchargebackend.energy.api.dto.*;
import com.codibly.cleanchargebackend.energy.domain.DailyEnergyMixSummary;
import com.codibly.cleanchargebackend.energy.domain.EnergyDailySnapshot;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.shared.api.dto.FuelShareDto;

import java.util.List;
import java.util.Locale;

public final class EnergyMixApiMapper {

    private EnergyMixApiMapper() {}

    public static EnergyMixResponseDto toResponse(EnergyDailySnapshot snapshot) {
        List<EnergyMixDayDto> days = snapshot.days().stream()
                .map(EnergyMixApiMapper::toDay)
                .toList();
        return new EnergyMixResponseDto(
                snapshot.source().name().toLowerCase(Locale.ROOT).replace('_', '-'),
                snapshot.asOf(),
                snapshot.regionId(),
                snapshot.current().status(),
                toFuelShares(snapshot.current().fuelShare()),
                snapshot.current().cleanEnergyPercentage(),
                days,
                snapshot.freshness(),
                provenance(snapshot.generationProvenance()),
                provenance(snapshot.intensityProvenance())
        );
    }

    private static MetricProvenanceDto provenance(
            com.codibly.cleanchargebackend.energy.domain.EnergyMetricProvenance provenance
    ) {
        return provenance == null ? null : new MetricProvenanceDto(provenance.fetchedAt(), provenance.publishedAt());
    }

    private static EnergyMixDayDto toDay(DailyEnergyMixSummary summary) {
        return new EnergyMixDayDto(
                summary.date(),
                summary.expectedSlots(),
                summary.validSlots(),
                summary.coveragePercentage(),
                summary.status(),
                toFuelShares(summary.averageFuelShare()),
                summary.cleanEnergyPercentage()
        );
    }

    private static List<FuelShareDto> toFuelShares(java.util.Map<FuelType, Double> shares) {
        return shares.entrySet().stream()
                .map(e -> new FuelShareDto(fuelLabel(e.getKey()), e.getValue()))
                .toList();
    }

    private static String fuelLabel(FuelType type) {
        return type.name().toLowerCase(Locale.ROOT);
    }
}
