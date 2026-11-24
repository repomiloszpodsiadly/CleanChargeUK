package com.codibly.cleanchargebackend.energy.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.DailyEnergyMixSummary;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.RegionScope;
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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EnergyMixServiceTest {

    private static final ZoneId UK = ZoneId.of("Europe/London");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2025-01-01T12:00:00Z"), UK);
    private EnergyDataPort energyData;
    private EnergyMixService service;

    @BeforeEach
    void setUp() {
        energyData = mock(EnergyDataPort.class);
        service = new EnergyMixService(energyData, CLOCK);
    }

    @Test
    @DisplayName("getThreeDayMix: requests three UK calendar days")
    void getThreeDayMix_callsRepositoryWithBusinessMidnightRange() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of());

        service.getThreeDayMix();

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> toCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(energyData).getNationalGeneration(fromCaptor.capture(), toCaptor.capture());

        assertThat(fromCaptor.getValue().atZone(UK).toLocalTime()).isEqualTo(java.time.LocalTime.MIDNIGHT);
        assertThat(toCaptor.getValue().atZone(UK).toLocalTime()).isEqualTo(java.time.LocalTime.MIDNIGHT);
        assertThat(Duration.between(fromCaptor.getValue(), toCaptor.getValue())).isEqualTo(Duration.ofDays(3));
    }

    @Test
    @DisplayName("getThreeDayMix: groups domain slots by day and averages the mix")
    void getThreeDayMix_computesDailySummaries() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of(
                slot("2025-01-01T00:00:00Z", "gas", 40.0, "wind", 60.0),
                slot("2025-01-01T00:30:00Z", "gas", 20.0, "wind", 80.0),
                slot("2025-01-02T00:00:00Z", "gas", 10.0, "wind", 90.0)
        ));

        assertThat(service.getThreeDayMix()).containsExactly(
                summary("2025-01-01", 30.0, 70.0),
                summary("2025-01-02", 10.0, 90.0)
        );
    }

    @Test
    @DisplayName("getThreeDayMix: returns at most three sorted days")
    void getThreeDayMix_limitsToThreeDays() {
        when(energyData.getNationalGeneration(any(), any())).thenReturn(List.of(
                slot("2025-01-01T00:00:00Z", "wind", 100.0),
                slot("2025-01-02T00:00:00Z", "wind", 100.0),
                slot("2025-01-03T00:00:00Z", "wind", 100.0),
                slot("2025-01-04T00:00:00Z", "wind", 100.0)
        ));

        assertThat(service.getThreeDayMix()).containsExactly(
                summary("2025-01-01", 0.0, 100.0),
                summary("2025-01-02", 0.0, 100.0),
                summary("2025-01-03", 0.0, 100.0)
        );
    }

    private static DailyEnergyMixSummary summary(String date, double gas, double wind) {
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        if (gas > 0.0) mix.put(FuelType.fromApi("gas"), gas);
        mix.put(FuelType.fromApi("wind"), wind);
        return new DailyEnergyMixSummary(LocalDate.parse(date), RegionScope.NATIONAL, mix, wind);
    }

    private static GenerationSlot slot(String from, Object... values) {
        OffsetDateTime start = OffsetDateTime.parse(from);
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        for (int i = 0; i < values.length; i += 2) {
            mix.put(FuelType.fromApi((String) values[i]), (Double) values[i + 1]);
        }
        return new GenerationSlot(start, start.plusMinutes(30), mix);
    }
}
