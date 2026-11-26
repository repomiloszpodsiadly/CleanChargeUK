package com.codibly.cleanchargebackend.planner.domain;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OptimalChargingWindowCalculatorTest {

    @Test
    void calculatesEveryRequestedDurationUsingExactlyHalfHourSlots() {
        Instant now = Instant.parse("2025-01-01T00:00:00Z");
        List<GenerationSlot> slots = slots(now, 12, 10.0);

        for (int hours = 1; hours <= 6; hours++) {
            ChargingWindow result = OptimalChargingWindowCalculator.calculate(hours, slots, now);
            assertThat(result.status()).isEqualTo(WindowStatus.AVAILABLE);
            assertThat(Duration.between(result.start(), result.end())).isEqualTo(Duration.ofHours(hours));
        }
    }

    @Test
    void acceptsStartExactlyNowAndExcludesAlreadyStartedIntervals() {
        Instant now = Instant.parse("2025-01-01T10:00:00Z");
        List<GenerationSlot> data = new ArrayList<>();
        data.add(slot(now.minusSeconds(1800), 100.0));
        data.add(slot(now, 30.0));
        data.add(slot(now.plusSeconds(1800), 40.0));

        ChargingWindow result = OptimalChargingWindowCalculator.calculate(1, data, now);

        assertThat(result.status()).isEqualTo(WindowStatus.AVAILABLE);
        assertThat(result.start()).isEqualTo(now);
        assertThat(result.end()).isEqualTo(now.plusSeconds(3600));
        assertThat(result.averageCleanEnergyPercentage()).isEqualTo(35.0);
    }

    @Test
    void returnsTypedNoWindowForGapsAndInsufficientData() {
        Instant now = Instant.parse("2025-01-01T00:00:00Z");
        List<GenerationSlot> gap = List.of(slot(now, 30), slot(now.plusSeconds(3600), 90));

        ChargingWindow result = OptimalChargingWindowCalculator.calculate(1, gap, now);

        assertThat(result.status()).isEqualTo(WindowStatus.NO_WINDOW);
        assertThat(result.start()).isNull();
        assertThat(result.coverage().expectedSlots()).isEqualTo(96);
        assertThat(result.coverage().validSlots()).isEqualTo(2);
        assertThat(result.coverage().status()).isEqualTo(com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus.PARTIAL);
    }

    @Test
    void reportsAlignedAndNonAlignedRollingHorizonCoverage() {
        Instant aligned = Instant.parse("2025-01-01T00:00:00Z");
        ChargingWindow emptyAligned = OptimalChargingWindowCalculator.calculate(1, List.of(), aligned);
        assertThat(emptyAligned.coverage().expectedSlots()).isEqualTo(96);
        assertThat(emptyAligned.coverage().validSlots()).isZero();
        assertThat(emptyAligned.coverage().coveragePercentage()).isZero();
        assertThat(emptyAligned.coverage().status())
                .isEqualTo(com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus.UNAVAILABLE);

        Instant nonAligned = Instant.parse("2025-01-01T00:15:00Z");
        List<GenerationSlot> completeGrid = slots(nonAligned.plusSeconds(900), 95, 20.0);
        ChargingWindow complete = OptimalChargingWindowCalculator.calculate(1, completeGrid, nonAligned);
        assertThat(complete.coverage().expectedSlots()).isEqualTo(95);
        assertThat(complete.coverage().validSlots()).isEqualTo(95);
        assertThat(complete.coverage().coveragePercentage()).isEqualTo(100.0);
        assertThat(complete.coverage().status())
                .isEqualTo(com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus.COMPLETE);
    }

    @Test
    void partialSixHourForecastCanRecommendAnAvailableOneHourWindow() {
        Instant now = Instant.parse("2025-01-01T00:15:00Z");
        ChargingWindow result = OptimalChargingWindowCalculator.calculate(1,
                slots(now.plusSeconds(900), 12, 45.0), now);

        assertThat(result.status()).isEqualTo(WindowStatus.AVAILABLE);
        assertThat(result.coverage().expectedSlots()).isEqualTo(95);
        assertThat(result.coverage().validSlots()).isEqualTo(12);
        assertThat(result.coverage().status())
                .isEqualTo(com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus.PARTIAL);
    }

    @Test
    void reportsACompleteZeroCleanForecastAsAvailableRatherThanNoWindow() {
        Instant now = Instant.parse("2025-01-01T00:00:00Z");
        ChargingWindow result = OptimalChargingWindowCalculator.calculate(1, slots(now, 96, 0.0), now);

        assertThat(result.status()).isEqualTo(WindowStatus.AVAILABLE);
        assertThat(result.averageCleanEnergyPercentage()).isZero();
        assertThat(result.coverage().validSlots()).isEqualTo(96);
        assertThat(result.coverage().status())
                .isEqualTo(com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus.COMPLETE);
    }

    @Test
    void sortsAndDeduplicatesIdenticalIntervalsButRejectsConflictingDuplicates() {
        Instant now = Instant.parse("2025-01-01T00:00:00Z");
        GenerationSlot first = slot(now, 20);
        GenerationSlot next = slot(now.plusSeconds(1800), 80);
        ChargingWindow shuffled = OptimalChargingWindowCalculator.calculate(1, List.of(next, first, first), now);
        ChargingWindow conflict = OptimalChargingWindowCalculator.calculate(1,
                List.of(first, slot(now, 90), next), now);

        assertThat(shuffled.status()).isEqualTo(WindowStatus.AVAILABLE);
        assertThat(shuffled.start()).isEqualTo(now);
        assertThat(shuffled.averageCleanEnergyPercentage()).isEqualTo(50.0);
        assertThat(conflict.status()).isEqualTo(WindowStatus.NO_WINDOW);
    }

    @Test
    void includesWindowEndingExactlyAtTheRolling48HourBoundary() {
        Instant now = Instant.parse("2025-01-01T00:00:00Z");
        List<GenerationSlot> slots = List.of(
                slot(now.plus(Duration.ofHours(47)), 20),
                slot(now.plus(Duration.ofHours(47).plusMinutes(30)), 40),
                slot(now.plus(Duration.ofHours(48)), 100)
        );

        ChargingWindow result = OptimalChargingWindowCalculator.calculate(1, slots, now);

        assertThat(result.status()).isEqualTo(WindowStatus.AVAILABLE);
        assertThat(result.start()).isEqualTo(now.plus(Duration.ofHours(47)));
        assertThat(result.end()).isEqualTo(now.plus(Duration.ofHours(48)));
    }

    @Test
    void computesElapsedDurationAcrossBothLondonDstTransitions() {
        Instant springNow = Instant.parse("2025-03-30T00:30:00Z");
        ChargingWindow spring = OptimalChargingWindowCalculator.calculate(1,
                List.of(slot(springNow, 30), slot(springNow.plusSeconds(1800), 50)), springNow);
        Instant autumnNow = Instant.parse("2025-10-26T00:30:00Z");
        ChargingWindow autumn = OptimalChargingWindowCalculator.calculate(1,
                List.of(slot(autumnNow, 40), slot(autumnNow.plusSeconds(1800), 60)), autumnNow);

        assertThat(Duration.between(spring.start(), spring.end())).isEqualTo(Duration.ofHours(1));
        assertThat(Duration.between(autumn.start(), autumn.end())).isEqualTo(Duration.ofHours(1));
        assertThat(spring.end()).isEqualTo(springNow.plusSeconds(3600));
        assertThat(autumn.end()).isEqualTo(autumnNow.plusSeconds(3600));
    }

    @Test
    void choosesEarliestWindowWhenDecimalCleanTotalsTie() {
        Instant now = Instant.parse("2025-01-01T00:00:00Z");
        List<GenerationSlot> slots = List.of(
                slot(now, 10.1), slot(now.plusSeconds(1800), 20.2),
                slot(now.plusSeconds(3600), 10.1), slot(now.plusSeconds(5400), 20.2)
        );

        ChargingWindow result = OptimalChargingWindowCalculator.calculate(1, slots, now);

        assertThat(result.start()).isEqualTo(now);
        assertThat(result.averageCleanEnergyPercentage()).isEqualTo(15.15);
    }

    private static List<GenerationSlot> slots(Instant start, int count, double clean) {
        List<GenerationSlot> result = new ArrayList<>();
        for (int i = 0; i < count; i++) result.add(slot(start.plusSeconds(1800L * i), clean));
        return result;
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
