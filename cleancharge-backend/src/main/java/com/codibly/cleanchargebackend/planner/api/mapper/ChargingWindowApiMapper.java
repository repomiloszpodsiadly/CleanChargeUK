package com.codibly.cleanchargebackend.planner.api.mapper;

import com.codibly.cleanchargebackend.planner.api.dto.OptimalChargingWindowResponseDto;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindow;

public final class ChargingWindowApiMapper {

    private ChargingWindowApiMapper() {}

    public static OptimalChargingWindowResponseDto toResponse(OptimalChargingWindow window) {
        return new OptimalChargingWindowResponseDto(
                "carbon-intensity-api",
                window.region(),
                window.regionId(),
                window.asOf(),
                window.hours(),
                window.status(),
                window.start(),
                window.end(),
                window.averageCleanEnergyPercentage(),
                window.coverage().expectedSlots(),
                window.coverage().validSlots(),
                window.coverage().coveragePercentage(),
                window.coverage().status(),
                window.freshness(),
                provenance(window.generationProvenance()),
                provenance(window.intensityProvenance())
        );
    }

    private static com.codibly.cleanchargebackend.energy.api.dto.MetricProvenanceDto provenance(
            com.codibly.cleanchargebackend.energy.domain.EnergyMetricProvenance provenance
    ) {
        return provenance == null ? null : new com.codibly.cleanchargebackend.energy.api.dto.MetricProvenanceDto(
                provenance.fetchedAt(), provenance.publishedAt());
    }
}
