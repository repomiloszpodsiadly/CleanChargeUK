package com.codibly.cleanchargebackend.energy.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.RegionalEnergySlot;
import com.codibly.cleanchargebackend.energy.infrastructure.cache.EnergyForecastCache;
import com.codibly.cleanchargebackend.energy.infrastructure.cache.EnergyForecastCacheProperties;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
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
import static org.mockito.Mockito.*;

class EnergyMixServiceTest {

    private static final ZoneId UK = ZoneId.of("Europe/London");
    private static final Instant AS_OF = Instant.parse("2025-01-01T12:00:00Z");
    private EnergyDataPort energyData;
    private Clock clock;
    private EnergyForecastCache cache;
    private EnergyMixService service;

    @BeforeEach
    void setUp() {
        energyData = mock(EnergyDataPort.class);
        clock = Clock.fixed(AS_OF, UK);
        cache = new EnergyForecastCache(new EnergyForecastCacheProperties(), clock);
        service = new EnergyMixService(new EnergyForecastService(energyData, clock, cache), clock);
    }

    @AfterEach
    void closeCache() { cache.shutdown(); }

    @Test
    void requestsThreeLondonCalendarDaysAndReturnsExactlyThreeDates() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of());
        when(energyData.getNationalCarbonIntensity(any(), any())).thenReturn(List.of());

        var result = service.getDailyMix(null);

        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(energyData).getNationalGeneration(from.capture(), to.capture());
        verify(energyData).getNationalCarbonIntensity(any(), any());
        assertThat(from.getValue()).isEqualTo(Instant.parse("2025-01-01T00:00:00Z"));
        assertThat(to.getValue()).isEqualTo(Instant.parse("2025-01-04T00:00:00Z"));
        assertThat(Duration.between(from.getValue(), to.getValue())).isEqualTo(Duration.ofDays(3));
        assertThat(result.asOf()).isEqualTo(AS_OF);
        assertThat(result.regionId()).isNull();
        assertThat(result.days()).extracting(day -> day.date().toString())
                .containsExactly("2025-01-01", "2025-01-02", "2025-01-03");
        assertThat(result.current().status()).isEqualTo(EnergyDataStatus.UNAVAILABLE);
        assertThat(result.days()).allSatisfy(day -> assertThat(day.status()).isEqualTo(EnergyDataStatus.UNAVAILABLE));
    }

    @Test
    void queriesRegionalProviderForSelectedDnoId() {
        when(energyData.getRegionalEnergyBatch(any(), any()))
                .thenReturn(List.of(slot(CiRegion.LONDON.getId(), "2025-01-01T12:00:00Z", 75)));

        var result = service.getDailyMix(CiRegion.LONDON.getId());

        verify(energyData).getRegionalEnergyBatch(any(), any());
        verify(energyData, never()).getNationalGeneration(any(), any());
        assertThat(result.regionId()).isEqualTo(CiRegion.LONDON.getId());
        assertThat(result.current().status()).isEqualTo(EnergyDataStatus.COMPLETE);
        assertThat(result.current().cleanEnergyPercentage()).isEqualTo(75.0);
    }

    @Test
    void rejectsAggregateRegionIdsBecauseOnlyDnoRegionsAreInTheCatalog() {
        assertThatThrownBy(() -> service.getDailyMix(15))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("DNO region");
        verifyNoInteractions(energyData);
    }

    private static GenerationSlot slot(String from, double wind) {
        Map<com.codibly.cleanchargebackend.energy.domain.FuelType, Double> mix = new EnumMap<>(com.codibly.cleanchargebackend.energy.domain.FuelType.class);
        for (var fuel : com.codibly.cleanchargebackend.energy.domain.FuelType.values()) mix.put(fuel, 0.0);
        mix.put(com.codibly.cleanchargebackend.energy.domain.FuelType.WIND, wind);
        mix.put(com.codibly.cleanchargebackend.energy.domain.FuelType.GAS, 100.0 - wind);
        OffsetDateTime start = OffsetDateTime.parse(from);
        return new GenerationSlot(start, start.plusMinutes(30), mix);
    }

    private static RegionalEnergySlot slot(int regionId, String from, double wind) {
        GenerationSlot generation = slot(from, wind);
        Instant start = generation.from().toInstant();
        CarbonIntensitySlot intensity = new CarbonIntensitySlot(start, start.plusSeconds(1800),
                java.math.BigDecimal.valueOf(200), null);
        return new RegionalEnergySlot(regionId, start, start.plusSeconds(1800), generation, intensity);
    }
}
