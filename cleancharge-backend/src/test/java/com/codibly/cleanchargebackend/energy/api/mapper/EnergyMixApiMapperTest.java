package com.codibly.cleanchargebackend.energy.api.mapper;

import com.codibly.cleanchargebackend.energy.domain.*;
import com.codibly.cleanchargebackend.shared.api.dto.FuelShareDto;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnergyMixApiMapperTest {

    @Test
    void mapsSourceTimestampCoverageStatusAndNullablePercentages() {
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        for (FuelType fuel : FuelType.values()) mix.put(fuel, 0.0);
        mix.put(FuelType.GAS, 100.0);
        var days = List.of(
                new DailyEnergyMixSummary(LocalDate.parse("2025-01-01"), 48, 24, 50.0,
                        EnergyDataStatus.PARTIAL, mix, 0.0),
                new DailyEnergyMixSummary(LocalDate.parse("2025-01-02"), 48, 0, 0.0,
                        EnergyDataStatus.UNAVAILABLE, Map.of(), null),
                new DailyEnergyMixSummary(LocalDate.parse("2025-01-03"), 48, 0, 0.0,
                        EnergyDataStatus.UNAVAILABLE, Map.of(), null)
        );
        var current = new CurrentEnergyMixSummary(Instant.parse("2025-01-01T12:00:00Z"),
                EnergyDataStatus.COMPLETE, mix, 0.0);
        var response = EnergyMixApiMapper.toResponse(new EnergyDailySnapshot(
                EnergyDataSource.CARBON_INTENSITY_API, Instant.parse("2025-01-01T12:00:00Z"), null, current, days,
                ForecastFreshness.FRESH,
                new EnergyMetricProvenance(Instant.parse("2025-01-01T11:59:00Z"), null),
                new EnergyMetricProvenance(Instant.parse("2025-01-01T11:58:00Z"), null)));

        assertThat(response.source()).isEqualTo("carbon-intensity-api");
        assertThat(response.asOf()).isEqualTo(Instant.parse("2025-01-01T12:00:00Z"));
        assertThat(response.currentStatus()).isEqualTo(EnergyDataStatus.COMPLETE);
        assertThat(response.currentCleanEnergyPercentage()).isZero();
        assertThat(response.currentMix()).contains(new FuelShareDto("wind", 0.0));
        assertThat(response.days()).hasSize(3);
        assertThat(response.days().getFirst().coveragePercentage()).isEqualTo(50.0);
        assertThat(response.days().get(1).status()).isEqualTo(EnergyDataStatus.UNAVAILABLE);
        assertThat(response.days().get(1).cleanEnergyPercentage()).isNull();
        assertThat(response.freshness()).isEqualTo(ForecastFreshness.FRESH);
        assertThat(response.generationProvenance().fetchedAt()).isEqualTo(Instant.parse("2025-01-01T11:59:00Z"));
        assertThat(response.intensityProvenance().fetchedAt()).isEqualTo(Instant.parse("2025-01-01T11:58:00Z"));
    }

    @Test
    void failsFastForNullSnapshot() {
        assertThatThrownBy(() -> EnergyMixApiMapper.toResponse(null)).isInstanceOf(NullPointerException.class);
    }
}
