package com.codibly.cleanchargebackend.energy.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** One pure validity, duplicate, overlap, and range policy for all generation consumers. */
public final class GenerationSlotPolicy {

    private GenerationSlotPolicy() {}

    public static Result normalize(List<GenerationSlot> input) {
        return normalize(input, null, null);
    }

    /** Keeps only complete slots wholly inside the optional half-open time range. */
    public static Result normalize(List<GenerationSlot> input, Instant fromInclusive, Instant toExclusive) {
        Objects.requireNonNull(input, "input");
        if ((fromInclusive == null) != (toExclusive == null)
                || (fromInclusive != null && !toExclusive.isAfter(fromInclusive))) {
            throw new IllegalArgumentException("Generation range must be ordered and fully specified");
        }

        Map<Instant, List<GenerationSlot>> byStart = new TreeMap<>();
        int rejected = 0;
        int outsideRange = 0;
        for (GenerationSlot slot : input) {
            if (slot == null) {
                rejected++;
                continue;
            }
            Instant start = slot.from().toInstant();
            Instant end = slot.to().toInstant();
            if (fromInclusive != null && (start.isBefore(fromInclusive) || end.isAfter(toExclusive))) {
                outsideRange++;
                continue;
            }
            if (!slot.isValidHalfHourMix()) {
                rejected++;
                continue;
            }
            byStart.computeIfAbsent(start, ignored -> new ArrayList<>()).add(slot);
        }

        List<GenerationSlot> unique = new ArrayList<>();
        int duplicatesRemoved = 0;
        for (List<GenerationSlot> sameStart : byStart.values()) {
            GenerationSlot first = sameStart.getFirst();
            if (sameStart.stream().allMatch(slot -> sameIntervalAndMix(first, slot))) {
                unique.add(first);
                duplicatesRemoved += sameStart.size() - 1;
            } else {
                rejected += sameStart.size();
            }
        }

        unique.sort(Comparator.comparing(slot -> slot.from().toInstant()));
        boolean[] overlaps = new boolean[unique.size()];
        for (int index = 1; index < unique.size(); index++) {
            if (unique.get(index - 1).to().toInstant().isAfter(unique.get(index).from().toInstant())) {
                overlaps[index - 1] = true;
                overlaps[index] = true;
            }
        }
        List<GenerationSlot> normalized = new ArrayList<>(unique.size());
        for (int index = 0; index < unique.size(); index++) {
            if (overlaps[index]) rejected++;
            else normalized.add(unique.get(index));
        }
        return new Result(normalized, rejected, duplicatesRemoved, outsideRange);
    }

    private static boolean sameIntervalAndMix(GenerationSlot left, GenerationSlot right) {
        return left.from().toInstant().equals(right.from().toInstant())
                && left.to().toInstant().equals(right.to().toInstant())
                && left.fuelShare().equals(right.fuelShare());
    }

    public record Result(
            List<GenerationSlot> slots,
            int rejectedIntervalCount,
            int duplicateCount,
            int outsideRangeCount
    ) {
        public Result {
            slots = List.copyOf(slots);
        }
    }
}
