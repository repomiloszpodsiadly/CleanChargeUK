package com.codibly.cleanchargebackend.planner.domain;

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
    private static final Duration SLOT_DURATION = Duration.ofMinutes(30);

    private OptimalChargingWindowCalculator() {}

    public static ChargingWindow calculate(
            int hours,
            List<GenerationSlot> input,
            Instant now
    ) {
        if (hours < 1 || hours > 6) throw new IllegalArgumentException("hours must be between 1 and 6");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(now, "now");
        Instant horizonEnd = now.plus(Duration.ofHours(48));
        int expectedSlots = expectedSlots(now, horizonEnd);
        List<GenerationSlot> eligibleSlots = GenerationSlotPolicy.normalize(input, now, horizonEnd).slots();
        ForecastCoverage coverage = ForecastCoverage.of(expectedSlots, eligibleSlots.size());
        List<Interval> intervals = eligibleSlots
                .stream()
                .map(slot -> new Interval(slot, slot.cleanEnergyShare()))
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
        if (bestSum == null) return ChargingWindow.noWindow(hours, coverage);
        double average = bestSum.divide(BigDecimal.valueOf(requiredSlots), AVERAGE_CONTEXT).doubleValue();
        return new ChargingWindow(hours, WindowStatus.AVAILABLE, bestStart, bestEnd, average, coverage);
    }

    private static int expectedSlots(Instant asOf, Instant horizonEnd) {
        Instant firstEligibleStart = ceilToSlot(asOf);
        Instant lastEligibleEnd = floorToSlot(horizonEnd);
        return Math.toIntExact(Duration.between(firstEligibleStart, lastEligibleEnd).dividedBy(SLOT_DURATION));
    }

    private static Instant floorToSlot(Instant value) {
        long slotSeconds = SLOT_DURATION.toSeconds();
        return Instant.ofEpochSecond(Math.floorDiv(value.getEpochSecond(), slotSeconds) * slotSeconds);
    }

    private static Instant ceilToSlot(Instant value) {
        Instant floor = floorToSlot(value);
        return floor.equals(value) ? value : floor.plus(SLOT_DURATION);
    }

    private record Interval(GenerationSlot slot, BigDecimal cleanShare) {}
}
