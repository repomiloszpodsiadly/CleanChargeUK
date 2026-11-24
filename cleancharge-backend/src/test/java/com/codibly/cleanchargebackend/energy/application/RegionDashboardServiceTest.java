package com.codibly.cleanchargebackend.energy.application;

import com.codibly.cleanchargebackend.energy.application.model.RegionDashboardSummary;
import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RegionDashboardServiceTest {

    private static final ZoneId UK = ZoneId.of("Europe/London");
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2025-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW.toInstant(), UK);
    private EnergyDataPort energyData;
    private RegionDashboardService service;

    @BeforeEach
    void setUp() {
        energyData = mock(EnergyDataPort.class);
        service = new RegionDashboardService(energyData, CLOCK);
    }

    @Test
    @DisplayName("getRegionSummary: throws when the port returns no slots")
    void getRegionSummary_throwsWhenNoData() {
        CiRegion region = CiRegion.NORTH_SCOTLAND;
        when(energyData.getCiRegionGeneration(eq(region.getId()), any(), any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.getRegionSummary(region.getId()))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("No generation data is currently available");
    }

    @Test
    @DisplayName("getRegionSummary: requests 48 hours from the current truncated hour")
    void getRegionSummary_requests48Hours() {
        CiRegion region = CiRegion.NORTH_SCOTLAND;
        when(energyData.getCiRegionGeneration(eq(region.getId()), any(), any()))
                .thenReturn(slotsCoveringNowAndFuture());

        service.getRegionSummary(region.getId());

        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(energyData).getCiRegionGeneration(eq(region.getId()), from.capture(), to.capture());
        assertThat(from.getValue()).isEqualTo(from.getValue().truncatedTo(ChronoUnit.HOURS));
        assertThat(Duration.between(from.getValue(), to.getValue())).isEqualTo(Duration.ofHours(48));
    }

    @Test
    @DisplayName("getRegionSummary: returns domain mix and region metadata")
    void getRegionSummary_returnsDomainSummary() {
        CiRegion region = CiRegion.LONDON;
        List<GenerationSlot> slots = new ArrayList<>();
        slots.add(slot(NOW.minusMinutes(5), NOW.plusMinutes(25), 70.0));
        slots.addAll(futureSlots(NOW.plusMinutes(1), 20));
        when(energyData.getCiRegionGeneration(eq(region.getId()), any(), any())).thenReturn(slots);

        RegionDashboardSummary result = service.getRegionSummary(region.getId());

        assertThat(result.region()).isEqualTo(region);
        assertThat(result.currentMix())
                .containsEntry(FuelType.fromApi("wind"), 70.0)
                .containsEntry(FuelType.fromApi("gas"), 30.0);
    }

    @Test
    @DisplayName("getRegionSummary: returns charging windows for durations one through six hours")
    void getRegionSummary_returnsChargingWindows() {
        CiRegion region = CiRegion.NORTH_SCOTLAND;
        when(energyData.getCiRegionGeneration(eq(region.getId()), any(), any()))
                .thenReturn(slotsCoveringNowAndFuture());

        RegionDashboardSummary result = service.getRegionSummary(region.getId());

        assertThat(result.chargingWindows()).hasSize(6);
        assertThat(result.chargingWindows()).extracting(window -> window.hours()).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(result.chargingWindows()).allSatisfy(window -> {
            assertThat(Duration.between(window.start(), window.end()).toHours()).isEqualTo(window.hours());
            assertThat(window.averageCleanEnergyPercentage()).isBetween(0.0, 100.0);
        });
    }

    @Test
    @DisplayName("getRegionSummary: returns today and the next two UK business dates")
    void getRegionSummary_returnsThreeUkDays() {
        CiRegion region = CiRegion.NORTH_SCOTLAND;
        when(energyData.getCiRegionGeneration(eq(region.getId()), any(), any()))
                .thenReturn(slotsCoveringNowAndFuture());

        RegionDashboardSummary result = service.getRegionSummary(region.getId());

        assertThat(result.dailyMixes()).hasSize(3);
        assertThat(result.dailyMixes()).extracting(day -> day.date())
                .containsExactly(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 2), LocalDate.of(2025, 1, 3));
    }

    private static List<GenerationSlot> slotsCoveringNowAndFuture() {
        List<GenerationSlot> all = new ArrayList<>();
        all.add(slot(NOW.minusMinutes(5), NOW.plusMinutes(25), 60.0));
        all.addAll(futureSlots(NOW.plusMinutes(1), 20));
        return all;
    }

    private static List<GenerationSlot> futureSlots(OffsetDateTime firstStart, int count) {
        List<GenerationSlot> slots = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            slots.add(slot(firstStart.plusMinutes(30L * i), firstStart.plusMinutes(30L * i + 30), Math.min(100.0, 10 + i * 2)));
        }
        return slots;
    }

    private static GenerationSlot slot(OffsetDateTime from, OffsetDateTime to, double clean) {
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        mix.put(FuelType.fromApi("wind"), clean);
        mix.put(FuelType.fromApi("gas"), 100.0 - clean);
        return new GenerationSlot(from, to, mix);
    }
}
