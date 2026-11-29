package com.codibly.cleanchargebackend.energy.domain;

import java.time.Instant;
import java.time.Duration;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** One pure validity, duplicate, overlap, and range policy for all generation consumers. */
public final class GenerationSlotPolicy {

    private static final Duration SLOT_DURATION = Duration.ofMinutes(30);
    private static final BigDecimal MIX_TOTAL = BigDecimal.valueOf(100);
    private static final BigDecimal MIX_TOTAL_TOLERANCE = new BigDecimal("1.2");
    private static final BigDecimal CLEAN_SHARE_ROUNDING_TOLERANCE = new BigDecimal("0.5");

    private GenerationSlotPolicy() {}

    public static void validateFuelShare(Double share) {
        if (share == null || !Double.isFinite(share) || share < 0.0 || share > 100.0) {
            throw new IllegalArgumentException("Fuel shares must be finite and between 0 and 100");
        }
    }

    public static void validate(GenerationSlot slot) {
        Objects.requireNonNull(slot, "slot");
        validateInterval(slot.from().toInstant(), slot.to().toInstant());
        if (!slot.hasCompleteFuelMix()) {
            throw new IllegalArgumentException("Generation slot must be an aligned complete half-hour mix");
        }

        BigDecimal total = BigDecimal.ZERO;
        for (Double share : slot.fuelShare().values()) {
            validateFuelShare(share);
            total = total.add(BigDecimal.valueOf(share));
        }
        if (total.subtract(MIX_TOTAL).abs().compareTo(MIX_TOTAL_TOLERANCE) > 0) {
            throw new IllegalArgumentException("Generation mix total is outside the accepted tolerance");
        }
        if (slot.uncappedCleanEnergyShare().subtract(MIX_TOTAL)
                .compareTo(CLEAN_SHARE_ROUNDING_TOLERANCE) > 0) {
            throw new IllegalArgumentException("Clean energy share exceeds the accepted rounding tolerance");
        }
    }

    public static void validateInterval(Instant from, Instant to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (!Duration.between(from, to).equals(SLOT_DURATION)
                || from.getNano() != 0 || to.getNano() != 0
                || Math.floorMod(from.getEpochSecond(), SLOT_DURATION.toSeconds()) != 0) {
            throw new IllegalArgumentException("Energy interval must be an aligned complete half-hour slot");
        }
    }

    public static boolean isValid(GenerationSlot slot) {
        if (slot == null) return false;
        try {
            validate(slot);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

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
            if (!isValid(slot)) {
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
