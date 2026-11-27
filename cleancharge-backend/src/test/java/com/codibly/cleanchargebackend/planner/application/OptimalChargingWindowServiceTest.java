package com.codibly.cleanchargebackend.planner.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.application.EnergyForecastService;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.RegionalEnergySlot;
import com.codibly.cleanchargebackend.energy.infrastructure.cache.EnergyForecastCache;
import com.codibly.cleanchargebackend.energy.infrastructure.cache.EnergyForecastCacheProperties;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.WindowStatus;
import com.codibly.cleanchargebackend.shared.exception.InvalidRequestException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OptimalChargingWindowServiceTest {

    private static final Instant NOW = Instant.parse("2025-01-01T00:15:00Z");
    private EnergyDataPort energyData;
    private OptimalChargingWindowService service;
    private EnergyForecastCache cache;

    @BeforeEach
    void setUp() {
        energyData = mock(EnergyDataPort.class);
        Clock clock = Clock.fixed(NOW, ZoneId.of("Europe/London"));
        cache = new EnergyForecastCache(new EnergyForecastCacheProperties(), clock);
        service = new OptimalChargingWindowService(new EnergyForecastService(energyData, clock, cache), clock);
    }

    @AfterEach
    void closeCache() { cache.shutdown(); }

    @Test
    void rejectsInvalidDurationsBeforeRequestingData() {
        assertThatThrownBy(() -> service.findOptimalWindow(0, (Integer) null)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.findOptimalWindow(7, (Integer) null)).isInstanceOf(InvalidRequestException.class);
        verifyNoInteractions(energyData);
    }

    @Test
    void requestsNationalDataForOptionalNationalDefaultAndUsesSingleAsOfSnapshot() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of());
        when(energyData.getNationalCarbonIntensity(any(), any())).thenReturn(List.of());

        OptimalChargingWindow result = service.findOptimalWindow(1, (Integer) null);

        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(energyData).getNationalGeneration(from.capture(), to.capture());
        verify(energyData).getNationalCarbonIntensity(any(), any());
        assertThat(from.getValue()).isEqualTo(Instant.parse("2025-01-01T00:00:00Z"));
        assertThat(to.getValue()).isEqualTo(Instant.parse("2025-01-04T00:00:00Z"));
        assertThat(Duration.between(NOW, NOW.plus(Duration.ofHours(48)))).isEqualTo(Duration.ofHours(48));
        assertThat(result.asOf()).isEqualTo(NOW);
        assertThat(result.status()).isEqualTo(WindowStatus.NO_WINDOW);
        assertThat(result.hours()).isEqualTo(1);
        assertThat(result.start()).isNull();
        assertThat(result.averageCleanEnergyPercentage()).isNull();
        assertThat(result.coverage().expectedSlots()).isEqualTo(95);
        assertThat(result.coverage().validSlots()).isZero();
        assertThat(result.coverage().status()).isEqualTo(com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus.UNAVAILABLE);
    }

    @Test
    void requestsSelectedDnoRegionAndReturnsAvailableWindow() {
        when(energyData.getRegionalEnergyBatch(any(), any())).thenReturn(List.of(
                regionalSlot(13, "2025-01-01T00:30:00Z", 40),
                regionalSlot(13, "2025-01-01T01:00:00Z", 60)));

        OptimalChargingWindow result = service.findOptimalWindow(1, 13);

        verify(energyData).getRegionalEnergyBatch(any(), any());
        verify(energyData, never()).getNationalGeneration(any(), any());
        assertThat(result.regionId()).isEqualTo(13);
        assertThat(result.region()).isEqualTo("London");
        assertThat(result.status()).isEqualTo(WindowStatus.AVAILABLE);
        assertThat(result.start()).isEqualTo(Instant.parse("2025-01-01T00:30:00Z"));
        assertThat(result.end()).isEqualTo(Instant.parse("2025-01-01T01:30:00Z"));
        assertThat(result.coverage().expectedSlots()).isEqualTo(95);
        assertThat(result.coverage().validSlots()).isEqualTo(2);
        assertThat(result.coverage().status()).isEqualTo(com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus.PARTIAL);
    }

    @Test
    void emptyProviderResultIsNoWindowWhileProviderExceptionPropagates() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of());
        when(energyData.getNationalCarbonIntensity(any(), any())).thenReturn(List.of());
        assertThat(service.findOptimalWindow(6, (Integer) null).status()).isEqualTo(WindowStatus.NO_WINDOW);

        when(energyData.getNationalGeneration(any(), any())).thenThrow(new RuntimeException("test failure"));
        Clock later = Clock.fixed(NOW.plusSeconds(86400), ZoneId.of("Europe/London"));
        EnergyForecastCache laterCache = new EnergyForecastCache(new EnergyForecastCacheProperties(), later);
        OptimalChargingWindowService laterService = new OptimalChargingWindowService(
                new EnergyForecastService(energyData, later, laterCache), later);
        assertThatThrownBy(() -> laterService.findOptimalWindow(1, (Integer) null))
                .isInstanceOf(RuntimeException.class).hasMessage("test failure");
        laterCache.shutdown();
    }

    @Test
    void rejectsNonDnoRegionIdForCanonicalQuery() {
        assertThatThrownBy(() -> service.findOptimalWindow(1, 15))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("DNO region");
        verifyNoInteractions(energyData);
    }

    private static GenerationSlot slot(String from, double wind) {
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        for (FuelType fuel : FuelType.values()) mix.put(fuel, 0.0);
        mix.put(FuelType.WIND, wind);
        mix.put(FuelType.GAS, 100.0 - wind);
        OffsetDateTime start = OffsetDateTime.parse(from);
        return new GenerationSlot(start, start.plusMinutes(30), mix);
    }

    private static RegionalEnergySlot regionalSlot(int regionId, String from, double wind) {
        GenerationSlot generation = slot(from, wind);
        Instant start = generation.from().toInstant();
        CarbonIntensitySlot intensity = new CarbonIntensitySlot(start, start.plusSeconds(1800),
                java.math.BigDecimal.valueOf(180), null);
        return new RegionalEnergySlot(regionId, start, start.plusSeconds(1800), generation, intensity);
    }
}
