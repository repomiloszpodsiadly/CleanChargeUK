package com.codibly.cleanchargebackend.energy.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnergyForecastSnapshotFactoryTest {

    private static final Instant FROM = Instant.parse("2025-01-01T10:00:00Z");
    private static final Instant TO = FROM.plusSeconds(3600);
    private static final Instant AS_OF = FROM.plusSeconds(600);

    @Test
    void joinsMetricsByUtcInstantAndKeepsMissingValuesDistinctFromZero() {
        GenerationSlot generation = generation("2025-01-01T11:00:00+01:00");
        CarbonIntensitySlot intensity = new CarbonIntensitySlot(FROM, FROM.plusSeconds(1800),
                BigDecimal.ZERO, null);

        EnergyForecastSnapshot snapshot = EnergyForecastSnapshotFactory.create(13,
                EnergyDataSource.CARBON_INTENSITY_API, FROM, TO, AS_OF, FROM.plusSeconds(20),
                List.of(generation), FROM.plusSeconds(30), List.of(intensity));

        assertThat(snapshot.slots()).hasSize(1);
        assertThat(snapshot.slots().getFirst().generation()).isSameAs(generation);
        assertThat(snapshot.slots().getFirst().carbonIntensity().forecast()).isEqualByComparingTo("0");
        assertThat(snapshot.slots().getFirst().carbonIntensity().actual()).isNull();
        assertThat(snapshot.generationCoverage().validSlots()).isEqualTo(1);
        assertThat(snapshot.intensityCoverage().validSlots()).isEqualTo(1);
        assertThat(snapshot.generationProvenance().fetchedAt()).isNotEqualTo(snapshot.intensityProvenance().fetchedAt());
        assertThat(snapshot.generationProvenance().publishedAt()).isNull();
    }

    @Test
    void keepsMetricCompletenessIndependentAndLeavesWholeSlotGapsVisible() {
        GenerationSlot generation = generation("2025-01-01T10:00:00Z");
        CarbonIntensitySlot intensityOnly = new CarbonIntensitySlot(FROM.plusSeconds(1800), TO,
                null, BigDecimal.valueOf(0));

        EnergyForecastSnapshot snapshot = EnergyForecastSnapshotFactory.create(null,
                EnergyDataSource.CARBON_INTENSITY_API, FROM, TO, AS_OF, AS_OF, List.of(generation),
                AS_OF.plusSeconds(1), List.of(intensityOnly));

        assertThat(snapshot.slots()).hasSize(2);
        assertThat(snapshot.slots().get(0).generation()).isNotNull();
        assertThat(snapshot.slots().get(0).carbonIntensity()).isNull();
        assertThat(snapshot.slots().get(1).generation()).isNull();
        assertThat(snapshot.slots().get(1).carbonIntensity().actual()).isEqualByComparingTo("0");
        assertThat(snapshot.generationCoverage().status()).isEqualTo(EnergyDataStatus.PARTIAL);
        assertThat(snapshot.intensityCoverage().status()).isEqualTo(EnergyDataStatus.PARTIAL);
    }

    @Test
    void rejectsSnapshotsWhoseCoverageDoesNotMatchTheRangeOrSlots() {
        var normalized = EnergyForecastSnapshotFactory.create(null, EnergyDataSource.CARBON_INTENSITY_API,
                FROM, TO, AS_OF, AS_OF, List.of(), AS_OF, List.of());

        assertThatThrownBy(() -> new EnergyForecastSnapshot(null, normalized.source(), FROM, TO, 30, AS_OF,
                ForecastFreshness.FRESH,
                normalized.generationProvenance(), normalized.intensityProvenance(),
                EnergyMetricCoverage.of(2, 1), EnergyMetricCoverage.of(2, 0), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EnergyMetricCoverage.of(2, 3)).isInstanceOf(IllegalArgumentException.class);
    }

    private static GenerationSlot generation(String from) {
        OffsetDateTime start = OffsetDateTime.parse(from);
        Map<FuelType, Double> shares = new EnumMap<>(FuelType.class);
        for (FuelType fuel : FuelType.values()) shares.put(fuel, fuel == FuelType.GAS ? 100.0 : 0.0);
        return new GenerationSlot(start, start.plusMinutes(30), shares);
    }
}
