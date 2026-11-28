package com.codibly.cleanchargebackend.energy.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.RegionalEnergySlot;
import com.codibly.cleanchargebackend.energy.infrastructure.cache.EnergyForecastCache;
import com.codibly.cleanchargebackend.energy.infrastructure.cache.EnergyForecastCacheProperties;
import com.codibly.cleanchargebackend.planner.application.OptimalChargingWindowService;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EnergyForecastServiceTest {

    private static final Instant AS_OF = Instant.parse("2025-01-01T12:00:00Z");
    private EnergyForecastCache cache;

    @AfterEach
    void closeCache() { if (cache != null) cache.shutdown(); }

    @Test
    void dailyPlannerAndAllSixDurationsShareOneNationalSnapshotLoad() {
        EnergyDataPort provider = mock(EnergyDataPort.class);
        Clock clock = Clock.fixed(AS_OF, ZoneId.of("Europe/London"));
        cache = new EnergyForecastCache(new EnergyForecastCacheProperties(), clock);
        EnergyForecastService snapshots = new EnergyForecastService(provider, clock, cache);
        EnergyMixService daily = new EnergyMixService(snapshots, clock);
        OptimalChargingWindowService planner = new OptimalChargingWindowService(snapshots, clock);
        when(provider.getNationalGeneration(any(), any())).thenReturn(List.of(
                slot(AS_OF, 30), slot(AS_OF.plus(Duration.ofMinutes(30)), 40),
                slot(AS_OF.plus(Duration.ofHours(6)), 70), slot(AS_OF.plus(Duration.ofHours(6).plusMinutes(30)), 80),
                slot(AS_OF.plus(Duration.ofHours(10)), 90), slot(AS_OF.plus(Duration.ofHours(10).plusMinutes(30)), 95),
                slot(AS_OF.plus(Duration.ofHours(20)), 50), slot(AS_OF.plus(Duration.ofHours(20).plusMinutes(30)), 50),
                slot(AS_OF.plus(Duration.ofHours(30)), 60), slot(AS_OF.plus(Duration.ofHours(30).plusMinutes(30)), 60),
                slot(AS_OF.plus(Duration.ofHours(40)), 75), slot(AS_OF.plus(Duration.ofHours(40).plusMinutes(30)), 75)));
        when(provider.getNationalCarbonIntensity(any(), any())).thenReturn(List.of());

        daily.getDailyMix(null);
        for (int hours = 1; hours <= 6; hours++) planner.findOptimalWindow(hours, null);

        verify(provider).getNationalGeneration(any(), any());
        verify(provider).getNationalCarbonIntensity(any(), any());
        verify(provider, never()).getRegionalEnergyBatch(any(), any());
    }

    @Test
    void regionalBatchFetchIsReusedWhenTheSelectedDnoChanges() {
        EnergyDataPort provider = mock(EnergyDataPort.class);
        Clock clock = Clock.fixed(AS_OF, ZoneId.of("Europe/London"));
        cache = new EnergyForecastCache(new EnergyForecastCacheProperties(), clock);
        EnergyForecastService snapshots = new EnergyForecastService(provider, clock, cache);
        when(provider.getRegionalEnergyBatch(any(), any())).thenReturn(List.of(
                regionalSlot(1, AS_OF), regionalSlot(13, AS_OF)));

        var london = snapshots.loadThreeLondonDays(13, AS_OF);
        var northScotland = snapshots.loadThreeLondonDays(1, AS_OF);

        assertThat(london.regionId()).isEqualTo(13);
        assertThat(london.generationCoverage().validSlots()).isEqualTo(1);
        assertThat(northScotland.regionId()).isEqualTo(1);
        assertThat(northScotland.generationCoverage().validSlots()).isEqualTo(1);
        verify(provider).getRegionalEnergyBatch(any(), any());
        verify(provider, never()).getCiRegionGeneration(any(Integer.class), any(), any());
    }

    @Test
    void preservesIntensityWhenNationalGenerationFailsAndGenerationDependentRouteReturnsUnavailable() {
        EnergyDataPort provider = mock(EnergyDataPort.class);
        Clock clock = Clock.fixed(AS_OF, ZoneId.of("Europe/London"));
        cache = new EnergyForecastCache(new EnergyForecastCacheProperties(), clock);
        EnergyForecastService snapshots = new EnergyForecastService(provider, clock, cache);
        EnergyMixService daily = new EnergyMixService(snapshots, clock);
        when(provider.getNationalGeneration(any(), any()))
                .thenThrow(new DependencyUnavailableException("provider failure"));
        when(provider.getNationalCarbonIntensity(any(), any())).thenReturn(List.of(
                new CarbonIntensitySlot(AS_OF, AS_OF.plusSeconds(1800), BigDecimal.ZERO, null)));

        var snapshot = snapshots.loadThreeLondonDays(null, AS_OF);

        assertThat(snapshot.generationCoverage().validSlots()).isZero();
        assertThat(snapshot.generationProvenance()).isNull();
        assertThat(snapshot.intensityCoverage().validSlots()).isEqualTo(1);
        assertThat(snapshot.intensitySlots().getFirst().forecast()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(snapshot.intensityProvenance().fetchedAt()).isEqualTo(AS_OF);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> daily.getDailyMix(null))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("generation data");
    }

    @Test
    void preservesNationalGenerationWhenIntensityProviderFails() {
        EnergyDataPort provider = mock(EnergyDataPort.class);
        Clock clock = Clock.fixed(AS_OF, ZoneId.of("Europe/London"));
        cache = new EnergyForecastCache(new EnergyForecastCacheProperties(), clock);
        EnergyForecastService snapshots = new EnergyForecastService(provider, clock, cache);
        when(provider.getNationalGeneration(any(), any())).thenReturn(List.of(slot(AS_OF, 40)));
        when(provider.getNationalCarbonIntensity(any(), any()))
                .thenThrow(new DependencyUnavailableException("provider failure"));

        var snapshot = snapshots.loadThreeLondonDays(null, AS_OF);

        assertThat(snapshot.generationCoverage().validSlots()).isEqualTo(1);
        assertThat(snapshot.generationProvenance().fetchedAt()).isEqualTo(AS_OF);
        assertThat(snapshot.intensityCoverage().validSlots()).isZero();
        assertThat(snapshot.intensityProvenance()).isNull();
    }

    private static RegionalEnergySlot regionalSlot(int regionId, Instant from) {
        GenerationSlot generation = slot(from, 40);
        return new RegionalEnergySlot(regionId, from, from.plusSeconds(1800), generation, null);
    }

    private static GenerationSlot slot(Instant from, double wind) {
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        for (FuelType fuel : FuelType.values()) mix.put(fuel, 0.0);
        mix.put(FuelType.WIND, wind);
        mix.put(FuelType.GAS, 100.0 - wind);
        OffsetDateTime start = from.atOffset(java.time.ZoneOffset.UTC);
        return new GenerationSlot(start, start.plusMinutes(30), mix);
    }
}
