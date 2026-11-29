package com.codibly.cleanchargebackend.energy.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GenerationSlotPolicyTest {

    private static final Instant FROM = Instant.parse("2025-01-01T10:00:00Z");
    private static final Instant TO = Instant.parse("2025-01-01T11:00:00Z");

    @Test
    void sortsDeduplicatesAndFiltersOutsideTheRequestedRange() {
        GenerationSlot before = slot("2025-01-01T09:30:00Z", 10.0);
        GenerationSlot first = slot("2025-01-01T10:00:00Z", 20.0);
        GenerationSlot second = slot("2025-01-01T10:30:00Z", 30.0);
        GenerationSlot after = slot("2025-01-01T11:00:00Z", 40.0);

        var result = GenerationSlotPolicy.normalize(List.of(after, second, first, before, first), FROM, TO);

        assertThat(result.slots()).containsExactly(first, second);
        assertThat(result.duplicateCount()).isEqualTo(1);
        assertThat(result.outsideRangeCount()).isEqualTo(2);
        assertThat(result.rejectedIntervalCount()).isZero();
    }

    @Test
    void preservesGapsAndIndependentValidSlotsAroundMalformedData() {
        GenerationSlot first = slot("2025-01-01T10:00:00Z", 20.0);
        GenerationSlot malformed = incompleteSlot("2025-01-01T10:30:00Z");
        GenerationSlot last = slot("2025-01-01T11:00:00Z", 30.0);

        var result = GenerationSlotPolicy.normalize(List.of(last, malformed, first));

        assertThat(result.slots()).containsExactly(first, last);
        assertThat(result.rejectedIntervalCount()).isEqualTo(1);
    }

    @Test
    void rejectsEveryConflictingDuplicateButKeepsOtherIntervals() {
        GenerationSlot first = slot("2025-01-01T10:00:00Z", 20.0);
        GenerationSlot conflict = slot("2025-01-01T10:00:00Z", 30.0);
        GenerationSlot next = slot("2025-01-01T10:30:00Z", 40.0);

        var result = GenerationSlotPolicy.normalize(List.of(first, conflict, next));

        assertThat(result.slots()).containsExactly(next);
        assertThat(result.rejectedIntervalCount()).isEqualTo(2);
    }

    @Test
    void acceptsSmallCleanShareRoundingButRejectsLargerOvershootAndSubsecondBoundaries() {
        GenerationSlot roundedClean = roundedCleanSlot("2025-01-01T10:00:00Z", 0.1);
        GenerationSlot excessiveClean = roundedCleanSlot("2025-01-01T10:30:00Z", 0.6);
        GenerationSlot subsecond = new GenerationSlot(
                OffsetDateTime.parse("2025-01-01T11:00:00.000000001Z"),
                OffsetDateTime.parse("2025-01-01T11:30:00.000000001Z"), fullMix(40.0, 60.0));

        var result = GenerationSlotPolicy.normalize(List.of(roundedClean, excessiveClean, subsecond));

        assertThat(roundedClean.cleanEnergyShare()).isEqualByComparingTo("100");
        assertThat(roundedClean.cleanEnergyPercentage()).isEqualTo(100.0);
        assertThat(result.slots()).containsExactly(roundedClean);
        assertThat(result.rejectedIntervalCount()).isEqualTo(2);
    }

    @Test
    void acceptsDocumentedTotalRoundingToleranceWhenEveryPublishedShareIsValid() {
        GenerationSlot tolerated = slotWithShares("2025-01-01T10:00:00Z", 100.0, 0.5);

        assertThat(GenerationSlotPolicy.isValid(tolerated)).isTrue();
        assertThat(GenerationSlotPolicy.normalize(List.of(tolerated)).slots()).containsExactly(tolerated);
    }

    @Test
    void rejectsCleanShareAboveTheRoundingToleranceWhenEachFuelShareIsIndividuallyValid() {
        Map<FuelType, Double> shares = new EnumMap<>(FuelType.class);
        for (FuelType fuel : FuelType.values()) shares.put(fuel, 0.0);
        shares.put(FuelType.WIND, 60.0);
        shares.put(FuelType.SOLAR, 40.6);
        GenerationSlot excessiveClean = new GenerationSlot(
                OffsetDateTime.parse("2025-01-01T10:00:00Z"),
                OffsetDateTime.parse("2025-01-01T10:30:00Z"), shares);

        assertThat(GenerationSlotPolicy.isValid(excessiveClean)).isFalse();
        assertThat(GenerationSlotPolicy.normalize(List.of(excessiveClean)).slots()).isEmpty();
    }

    private static GenerationSlot slot(String from, double clean) {
        return slotWithShares(from, clean, 100.0 - clean);
    }

    private static GenerationSlot slotWithShares(String from, double clean, double gas) {
        OffsetDateTime start = OffsetDateTime.parse(from);
        return new GenerationSlot(start, start.plusMinutes(30), fullMix(clean, gas));
    }

    private static GenerationSlot roundedCleanSlot(String from, double solar) {
        OffsetDateTime start = OffsetDateTime.parse(from);
        Map<FuelType, Double> shares = fullMix(100.0, 0.0);
        shares.put(FuelType.SOLAR, solar);
        return new GenerationSlot(start, start.plusMinutes(30), shares);
    }

    private static Map<FuelType, Double> fullMix(double clean, double gas) {
        Map<FuelType, Double> shares = new EnumMap<>(FuelType.class);
        for (FuelType fuel : FuelType.values()) shares.put(fuel, 0.0);
        shares.put(FuelType.WIND, clean);
        shares.put(FuelType.GAS, gas);
        return shares;
    }

    private static GenerationSlot incompleteSlot(String from) {
        OffsetDateTime start = OffsetDateTime.parse(from);
        return new GenerationSlot(start, start.plusMinutes(30), Map.of(FuelType.GAS, 100.0));
    }
}
