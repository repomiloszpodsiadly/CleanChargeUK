package com.codibly.cleanchargebackend.planner.api.mapper;

import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.ForecastCoverage;
import com.codibly.cleanchargebackend.planner.domain.WindowStatus;
import com.codibly.cleanchargebackend.energy.domain.EnergyMetricProvenance;
import com.codibly.cleanchargebackend.energy.domain.ForecastFreshness;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChargingWindowApiMapperTest {

    @Test
    void mapsAvailableAndNoWindowResultsWithoutInventingTimes() {
        Instant now = Instant.parse("2025-01-01T00:00:00Z");
        var available = ChargingWindowApiMapper.toResponse(new OptimalChargingWindow(
                13, "London", now, 1, WindowStatus.AVAILABLE, now, now.plusSeconds(3600), 55.5,
                ForecastCoverage.of(96, 2), ForecastFreshness.STALE,
                new EnergyMetricProvenance(now.minusSeconds(60), null),
                new EnergyMetricProvenance(now.minusSeconds(120), null)));
        var noWindow = ChargingWindowApiMapper.toResponse(new OptimalChargingWindow(
                null, "NATIONAL", now, 6, WindowStatus.NO_WINDOW, null, null, null,
                ForecastCoverage.of(96, 0)));

        assertThat(available.source()).isEqualTo("carbon-intensity-api");
        assertThat(available.regionId()).isEqualTo(13);
        assertThat(available.hours()).isEqualTo(1);
        assertThat(available.status()).isEqualTo(WindowStatus.AVAILABLE);
        assertThat(available.averageCleanEnergyPercentage()).isEqualTo(55.5);
        assertThat(available.expectedSlots()).isEqualTo(96);
        assertThat(available.validSlots()).isEqualTo(2);
        assertThat(available.coverageStatus()).isEqualTo(com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus.PARTIAL);
        assertThat(available.freshness()).isEqualTo(ForecastFreshness.STALE);
        assertThat(available.generationProvenance().fetchedAt()).isEqualTo(now.minusSeconds(60));
        assertThat(available.intensityProvenance().fetchedAt()).isEqualTo(now.minusSeconds(120));
        assertThat(noWindow.status()).isEqualTo(WindowStatus.NO_WINDOW);
        assertThat(noWindow.coverageStatus()).isEqualTo(com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus.UNAVAILABLE);
        assertThat(noWindow.start()).isNull();
        assertThat(noWindow.end()).isNull();
        assertThat(noWindow.averageCleanEnergyPercentage()).isNull();
    }

    @Test
    void failsFastForNullWindow() {
        assertThatThrownBy(() -> ChargingWindowApiMapper.toResponse(null)).isInstanceOf(NullPointerException.class);
    }
}
