package com.codibly.cleanchargebackend.planner.domain;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlotPolicy;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Shared O(N log N) normalization followed by an O(N) rolling scan; decimal shares rank before conversion. */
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
        List<Interval> intervals = GenerationSlotPolicy.normalize(input, now, now.plus(Duration.ofHours(48)))
                .slots().stream()
                .map(slot -> new Interval(slot, cleanShare(slot)))
                .toList();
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

    private static BigDecimal cleanShare(GenerationSlot slot) {
        return slot.fuelShare().entrySet().stream()
                .filter(entry -> entry.getKey().isClean())
                .map(entry -> BigDecimal.valueOf(entry.getValue()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private record Interval(GenerationSlot slot, BigDecimal cleanShare) {}
}
