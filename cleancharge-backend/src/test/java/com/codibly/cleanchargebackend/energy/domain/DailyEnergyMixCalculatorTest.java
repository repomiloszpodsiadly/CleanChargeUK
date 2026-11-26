package com.codibly.cleanchargebackend.energy.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DailyEnergyMixCalculatorTest {

    private static final ZoneId LONDON = ZoneId.of("Europe/London");

    @Test
    void calculatesExpectedSlotsFromLondonDayBoundariesAcrossDst() {
        var spring = DailyEnergyMixCalculator.calculateDays(List.of(), LocalDate.parse("2025-03-30"), LONDON);
        var autumn = DailyEnergyMixCalculator.calculateDays(List.of(), LocalDate.parse("2025-10-26"), LONDON);

        assertThat(spring).extracting(DailyEnergyMixSummary::expectedSlots).containsExactly(46, 48, 48);
        assertThat(autumn.getFirst().expectedSlots()).isEqualTo(50);
    }

    @Test
    void representsPartialCoverageAndValidZeroSeparatelyFromUnavailable() {
        GenerationSlot zeroClean = slot("2025-01-01T00:00:00Z", 0.0);

        var days = DailyEnergyMixCalculator.calculateDays(List.of(zeroClean), LocalDate.parse("2025-01-01"), LONDON);

        assertThat(days).hasSize(3);
        assertThat(days.getFirst().status()).isEqualTo(EnergyDataStatus.PARTIAL);
        assertThat(days.getFirst().expectedSlots()).isEqualTo(48);
        assertThat(days.getFirst().validSlots()).isEqualTo(1);
        assertThat(days.getFirst().coveragePercentage()).isCloseTo(100.0 / 48, org.assertj.core.data.Offset.offset(0.000001));
        assertThat(days.getFirst().cleanEnergyPercentage()).isZero();
        assertThat(days.getFirst().averageFuelShare()).containsEntry(FuelType.WIND, 0.0);
        assertThat(days.get(1).status()).isEqualTo(EnergyDataStatus.UNAVAILABLE);
        assertThat(days.get(1).cleanEnergyPercentage()).isNull();
        assertThat(days.get(1).averageFuelShare()).isEmpty();
    }

    @Test
    void rejectsIncompleteMixAndConflictingDuplicatesWithoutCountingThem() {
        GenerationSlot complete = slot("2025-01-01T00:00:00Z", 80.0);
        GenerationSlot conflict = slot("2025-01-01T00:00:00Z", 20.0);
        var incompleteMap = new EnumMap<FuelType, Double>(FuelType.class);
        incompleteMap.put(FuelType.GAS, 100.0);
        GenerationSlot incomplete = new GenerationSlot(
                OffsetDateTime.parse("2025-01-01T00:30:00Z"),
                OffsetDateTime.parse("2025-01-01T01:00:00Z"), incompleteMap);

        var day = DailyEnergyMixCalculator.calculateDays(List.of(complete, conflict, incomplete),
                LocalDate.parse("2025-01-01"), LONDON).getFirst();

        assertThat(day.status()).isEqualTo(EnergyDataStatus.UNAVAILABLE);
        assertThat(day.validSlots()).isZero();
        assertThat(day.cleanEnergyPercentage()).isNull();
    }

    @Test
    void currentMixRequiresTheSlotContainingAsOfAndDoesNotFallBack() {
        GenerationSlot slot = slot("2025-01-01T00:00:00Z", 60.0);
        var present = DailyEnergyMixCalculator.calculateCurrent(List.of(slot), Instant.parse("2025-01-01T00:29:59Z"));
        var boundary = DailyEnergyMixCalculator.calculateCurrent(List.of(slot), Instant.parse("2025-01-01T00:30:00Z"));

        assertThat(present.status()).isEqualTo(EnergyDataStatus.COMPLETE);
        assertThat(present.cleanEnergyPercentage()).isEqualTo(60.0);
        assertThat(boundary.status()).isEqualTo(EnergyDataStatus.UNAVAILABLE);
        assertThat(boundary.fuelShare()).isEmpty();
        assertThat(boundary.cleanEnergyPercentage()).isNull();
    }

    private static GenerationSlot slot(String from, double wind) {
        var mix = new EnumMap<FuelType, Double>(FuelType.class);
        for (FuelType fuel : FuelType.values()) mix.put(fuel, 0.0);
        mix.put(FuelType.WIND, wind);
        mix.put(FuelType.GAS, 100.0 - wind);
        OffsetDateTime start = OffsetDateTime.parse(from);
        return new GenerationSlot(start, start.plusMinutes(30), mix);
    }
}
