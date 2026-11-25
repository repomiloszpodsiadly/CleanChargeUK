package com.codibly.cleanchargebackend.planner.domain;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Pure O(N) rolling-window calculation. Decimal input shares are compared before final conversion. */
public final class OptimalChargingWindowCalculator {

    private static final MathContext AVERAGE_CONTEXT = MathContext.DECIMAL128;

    private OptimalChargingWindowCalculator() {}

    public static ChargingWindow calculate(
            int hours,
            List<GenerationSlot> input,
            Instant now
    ) {
        if (hours < 1 || hours > 6) throw new IllegalArgumentException("hours must be between 1 and 6");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(now, "now");
        List<Interval> intervals = normalize(input, now, now.plus(Duration.ofHours(48)));
        int requiredSlots = hours * 2;
        BigDecimal rollingSum = BigDecimal.ZERO;
        BigDecimal bestSum = null;
        Instant bestStart = null;
        Instant bestEnd = null;
        int segmentStart = 0;
        for (int i = 0; i < intervals.size(); i++) {
            if (i > 0 && !intervals.get(i - 1).slot().to().toInstant().equals(intervals.get(i).slot().from().toInstant())) {
                segmentStart = i;
                rollingSum = BigDecimal.ZERO;
            }
            rollingSum = rollingSum.add(intervals.get(i).cleanShare());
            int segmentLength = i - segmentStart + 1;
            if (segmentLength > requiredSlots) rollingSum = rollingSum.subtract(intervals.get(i - requiredSlots).cleanShare());
            if (segmentLength >= requiredSlots) {
                Instant candidateStart = intervals.get(i - requiredSlots + 1).slot().from().toInstant();
                Instant candidateEnd = intervals.get(i).slot().to().toInstant();
                if (bestSum == null || rollingSum.compareTo(bestSum) > 0) {
                    bestSum = rollingSum;
                    bestStart = candidateStart;
                    bestEnd = candidateEnd;
                }
            }
        }
        if (bestSum == null) return ChargingWindow.noWindow(hours);
        double average = bestSum.divide(BigDecimal.valueOf(requiredSlots), AVERAGE_CONTEXT).doubleValue();
        return new ChargingWindow(hours, WindowStatus.AVAILABLE, bestStart, bestEnd, average);
    }

    private static List<Interval> normalize(List<GenerationSlot> input, Instant now, Instant horizon) {
        Map<Instant, List<GenerationSlot>> byStart = new HashMap<>();
        for (GenerationSlot slot : input) {
            if (slot == null || !slot.isValidHalfHourMix()) continue;
            byStart.computeIfAbsent(slot.from().toInstant(), ignored -> new ArrayList<>()).add(slot);
        }
        List<Interval> unique = new ArrayList<>();
        for (List<GenerationSlot> sameStart : byStart.values()) {
            GenerationSlot first = sameStart.getFirst();
            if (sameStart.stream().allMatch(slot -> sameIntervalAndMix(first, slot))) {
                Instant from = first.from().toInstant();
                Instant to = first.to().toInstant();
                if (!from.isBefore(now) && !to.isAfter(horizon)) unique.add(new Interval(first, cleanShare(first)));
            }
        }
        unique.sort(Comparator.comparing(interval -> interval.slot().from().toInstant()));
        boolean[] overlaps = new boolean[unique.size()];
        for (int i = 1; i < unique.size(); i++) {
            if (unique.get(i - 1).slot().to().toInstant().isAfter(unique.get(i).slot().from().toInstant())) {
                overlaps[i - 1] = true;
                overlaps[i] = true;
            }
        }
        List<Interval> result = new ArrayList<>();
        for (int i = 0; i < unique.size(); i++) if (!overlaps[i]) result.add(unique.get(i));
        return result;
    }

    private static BigDecimal cleanShare(GenerationSlot slot) {
        return slot.fuelShare().entrySet().stream()
                .filter(entry -> entry.getKey().isClean())
                .map(entry -> BigDecimal.valueOf(entry.getValue()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean sameIntervalAndMix(GenerationSlot left, GenerationSlot right) {
        return left.from().toInstant().equals(right.from().toInstant())
                && left.to().toInstant().equals(right.to().toInstant())
                && left.fuelShare().equals(right.fuelShare());
    }

    private record Interval(GenerationSlot slot, BigDecimal cleanShare) {}
}
