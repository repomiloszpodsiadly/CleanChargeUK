package com.codibly.cleanchargebackend.planner.domain;

import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;

import java.time.OffsetDateTime;
import java.util.List;

/** Pure sliding-window calculation shared by planner and regional dashboard use cases. */
public final class OptimalChargingWindowCalculator {

    private OptimalChargingWindowCalculator() {}

    public static ChargingWindow calculate(
            int hours,
            List<GenerationSlot> generationSlots,
            OffsetDateTime earliestStart
    ) {
        if (hours < 1 || hours > 6) {
            throw new IllegalArgumentException("hours must be between 1 and 6");
        }

        List<GenerationSlot> slots = generationSlots.stream()
                .filter(slot -> earliestStart == null || !slot.from().isBefore(earliestStart))
                .toList();

        int windowSize = hours * 2;
        if (slots.size() < windowSize) {
            throw new IllegalStateException("Not enough data for requested window");
        }

        double[] cleanPercentages = slots.stream()
                .mapToDouble(OptimalChargingWindowCalculator::cleanPercentage)
                .toArray();

        double windowSum = 0.0;
        for (int i = 0; i < windowSize; i++) {
            windowSum += cleanPercentages[i];
        }

        double bestSum = windowSum;
        int bestStart = 0;
        for (int start = 1; start <= slots.size() - windowSize; start++) {
            windowSum = windowSum - cleanPercentages[start - 1] + cleanPercentages[start + windowSize - 1];
            if (windowSum > bestSum) {
                bestSum = windowSum;
                bestStart = start;
            }
        }

        OffsetDateTime start = slots.get(bestStart).from();
        return new ChargingWindow(hours, start, start.plusHours(hours), bestSum / windowSize);
    }

    private static double cleanPercentage(GenerationSlot slot) {
        return slot.fuelShare().entrySet().stream()
                .filter(entry -> entry.getKey().isClean())
                .mapToDouble(java.util.Map.Entry::getValue)
                .sum();
    }
}
