package com.codibly.cleanchargebackend.energy.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Duplicate, overlap and range policy for emissions slots. */
public final class CarbonIntensitySlotPolicy {

    private CarbonIntensitySlotPolicy() {}

    public static Result normalize(List<CarbonIntensitySlot> input, Instant fromInclusive, Instant toExclusive) {
        Objects.requireNonNull(input, "input");
        if ((fromInclusive == null) != (toExclusive == null)
                || (fromInclusive != null && !toExclusive.isAfter(fromInclusive))) {
            throw new IllegalArgumentException("Carbon intensity range must be ordered and fully specified");
        }
        Map<Instant, List<CarbonIntensitySlot>> byStart = new TreeMap<>();
        int rejected = 0;
        int outside = 0;
        for (CarbonIntensitySlot slot : input) {
            if (slot == null) {
                rejected++;
                continue;
            }
            if (fromInclusive != null && (slot.from().isBefore(fromInclusive) || slot.to().isAfter(toExclusive))) {
                outside++;
                continue;
            }
            byStart.computeIfAbsent(slot.from(), ignored -> new ArrayList<>()).add(slot);
        }
        List<CarbonIntensitySlot> unique = new ArrayList<>();
        int duplicates = 0;
        for (List<CarbonIntensitySlot> sameStart : byStart.values()) {
            CarbonIntensitySlot first = sameStart.getFirst();
            if (sameStart.stream().allMatch(first::equals)) {
                unique.add(first);
                duplicates += sameStart.size() - 1;
            } else {
                rejected += sameStart.size();
            }
        }
        List<CarbonIntensitySlot> normalized = new ArrayList<>();
        for (int index = 0; index < unique.size(); index++) {
            CarbonIntensitySlot slot = unique.get(index);
            boolean overlapsPrevious = index > 0 && unique.get(index - 1).to().isAfter(slot.from());
            boolean overlapsNext = index + 1 < unique.size() && slot.to().isAfter(unique.get(index + 1).from());
            if (overlapsPrevious || overlapsNext) rejected++;
            else normalized.add(slot);
        }
        return new Result(normalized, rejected, duplicates, outside);
    }

    public record Result(List<CarbonIntensitySlot> slots, int rejectedIntervalCount, int duplicateCount,
                         int outsideRangeCount) {
        public Result {
            slots = List.copyOf(slots);
        }
    }
}
