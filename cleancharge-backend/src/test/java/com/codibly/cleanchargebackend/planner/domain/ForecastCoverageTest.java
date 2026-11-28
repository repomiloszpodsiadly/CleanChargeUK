package com.codibly.cleanchargebackend.planner.domain;

import com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForecastCoverageTest {

    @Test
    void rejectsContradictoryCoveragePercentageStatusAndZeroExpectedRange() {
        assertThatThrownBy(() -> new ForecastCoverage(96, 48, 100.0, EnergyDataStatus.PARTIAL))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ForecastCoverage(96, 48, 50.1, EnergyDataStatus.PARTIAL))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ForecastCoverage.of(0, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
