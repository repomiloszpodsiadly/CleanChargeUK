package com.codibly.cleanchargebackend.planner.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.RegionScope;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindow;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OptimalChargingWindowServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2025-01-01T00:00:00Z"), ZoneId.of("Europe/London"));
    private EnergyDataPort energyData;
    private OptimalChargingWindowService service;

    @BeforeEach
    void setUp() {
        energyData = mock(EnergyDataPort.class);
        service = new OptimalChargingWindowService(energyData, CLOCK);
    }

    @Test
    @DisplayName("findOptimalWindow: rejects durations outside one to six hours")
    void findOptimalWindow_rejectsInvalidHoursBeforeFetchingData() {
        assertThatThrownBy(() -> service.findOptimalWindow(0, RegionScope.NATIONAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("hours must be between 1 and 6");
        assertThatThrownBy(() -> service.findOptimalWindow(7, RegionScope.NATIONAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("hours must be between 1 and 6");
        verifyNoInteractions(energyData);
    }

    @Test
    @DisplayName("findOptimalWindow: uses the national port for NATIONAL")
    void findOptimalWindow_usesNationalPort() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of(slot("2025-01-01T00:00:00Z", 10), slot("2025-01-01T00:30:00Z", 20)));

        service.findOptimalWindow(1, RegionScope.NATIONAL);

        verify(energyData).getNationalGeneration(any(), any());
        verify(energyData, never()).getRegionalGeneration(any(), any(), any());
    }

    @Test
    @DisplayName("findOptimalWindow: uses the regional port for non-national regions")
    void findOptimalWindow_usesRegionalPort() {
        when(energyData.getRegionalGeneration(eq(RegionScope.ENGLAND), any(), any()))
                .thenReturn(List.of(slot("2025-01-01T00:00:00Z", 10), slot("2025-01-01T00:30:00Z", 20)));

        service.findOptimalWindow(1, RegionScope.ENGLAND);

        verify(energyData).getRegionalGeneration(eq(RegionScope.ENGLAND), any(), any());
        verify(energyData, never()).getNationalGeneration(any(), any());
    }

    @Test
    @DisplayName("findOptimalWindow: requests 48 hours from the current truncated hour")
    void findOptimalWindow_requests48Hours() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of(slot("2025-01-01T00:00:00Z", 10), slot("2025-01-01T00:30:00Z", 20)));

        service.findOptimalWindow(1, RegionScope.NATIONAL);

        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(energyData).getNationalGeneration(from.capture(), to.capture());
        assertThat(from.getValue()).isEqualTo(from.getValue().truncatedTo(ChronoUnit.HOURS));
        assertThat(Duration.between(from.getValue(), to.getValue())).isEqualTo(Duration.ofHours(48));
    }

    @Test
    @DisplayName("findOptimalWindow: fails when there are too few slots")
    void findOptimalWindow_throwsWhenNotEnoughData() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of(
                slot("2025-01-01T00:00:00Z", 10), slot("2025-01-01T00:30:00Z", 20), slot("2025-01-01T01:00:00Z", 30)
        ));

        assertThatThrownBy(() -> service.findOptimalWindow(2, RegionScope.NATIONAL))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("Not enough generation data is currently available");
    }

    @Test
    @DisplayName("findOptimalWindow: selects the highest clean-energy average")
    void findOptimalWindow_selectsBestWindow() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of(
                slot("2025-01-01T00:00:00Z", 10),
                slot("2025-01-01T00:30:00Z", 10),
                slot("2025-01-01T01:00:00Z", 10),
                slot("2025-01-01T01:30:00Z", 10),
                slot("2025-01-01T02:00:00Z", 90),
                slot("2025-01-01T02:30:00Z", 90)
        ));

        OptimalChargingWindow result = service.findOptimalWindow(2, RegionScope.NATIONAL);

        assertThat(result.region()).isEqualTo(RegionScope.NATIONAL);
        assertThat(result.start()).isEqualTo(OffsetDateTime.parse("2025-01-01T01:00:00Z"));
        assertThat(result.end()).isEqualTo(OffsetDateTime.parse("2025-01-01T03:00:00Z"));
        assertThat(result.averageCleanEnergyPercentage()).isEqualTo(50.0);
    }

    private static GenerationSlot slot(String from, double cleanPercentage) {
        OffsetDateTime start = OffsetDateTime.parse(from);
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        mix.put(FuelType.fromApi("wind"), cleanPercentage);
        mix.put(FuelType.fromApi("gas"), 100.0 - cleanPercentage);
        return new GenerationSlot(start, start.plusMinutes(30), mix);
    }
}
