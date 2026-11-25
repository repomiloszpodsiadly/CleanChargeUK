package com.codibly.cleanchargebackend.energy.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Pure London-calendar aggregation shared by national, regional and overview use cases. */
public final class DailyEnergyMixCalculator {

    private static final long SLOT_SECONDS = Duration.ofMinutes(30).toSeconds();

    private DailyEnergyMixCalculator() {}

    public static List<DailyEnergyMixSummary> calculateDays(List<GenerationSlot> input, LocalDate firstDate, ZoneId zone) {
        Objects.requireNonNull(firstDate, "firstDate");
        Objects.requireNonNull(zone, "zone");
        List<GenerationSlot> slots = validDistinctSlots(input);
        List<DailyEnergyMixSummary> result = new ArrayList<>(3);
        for (int offset = 0; offset < 3; offset++) {
            LocalDate date = firstDate.plusDays(offset);
            Instant dayStart = date.atStartOfDay(zone).toInstant();
            Instant dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant();
            int expected = Math.toIntExact(Duration.between(dayStart, dayEnd).toSeconds() / SLOT_SECONDS);
            List<GenerationSlot> daySlots = slots.stream()
                    .filter(slot -> !slot.from().toInstant().isBefore(dayStart)
                            && !slot.to().toInstant().isAfter(dayEnd))
                    .toList();
            result.add(toDailySummary(date, expected, daySlots));
        }
        return List.copyOf(result);
    }

    public static CurrentEnergyMixSummary calculateCurrent(List<GenerationSlot> input, Instant asOf) {
        Objects.requireNonNull(asOf, "asOf");
        List<GenerationSlot> containing = validDistinctSlots(input).stream()
                .filter(slot -> !asOf.isBefore(slot.from().toInstant()) && asOf.isBefore(slot.to().toInstant()))
                .toList();
        if (containing.size() != 1) {
            return new CurrentEnergyMixSummary(asOf, EnergyDataStatus.UNAVAILABLE, Map.of(), null);
        }
        GenerationSlot slot = containing.getFirst();
        return new CurrentEnergyMixSummary(asOf, EnergyDataStatus.COMPLETE, slot.fuelShare(), slot.cleanEnergyPercentage());
    }

    private static DailyEnergyMixSummary toDailySummary(LocalDate date, int expectedSlots, List<GenerationSlot> slots) {
        int valid = slots.size();
        EnergyDataStatus status = valid == 0
                ? EnergyDataStatus.UNAVAILABLE
                : valid == expectedSlots ? EnergyDataStatus.COMPLETE : EnergyDataStatus.PARTIAL;
        if (valid == 0) {
            return new DailyEnergyMixSummary(date, expectedSlots, 0, 0.0, status, Map.of(), null);
        }
        EnumMap<FuelType, Double> sums = new EnumMap<>(FuelType.class);
        for (FuelType fuel : FuelType.values()) sums.put(fuel, 0.0);
        for (GenerationSlot slot : slots) {
            slot.fuelShare().forEach((fuel, share) -> sums.merge(fuel, share, Double::sum));
        }
        sums.replaceAll((fuel, total) -> total / valid);
        double clean = sums.entrySet().stream()
                .filter(entry -> entry.getKey().isClean())
                .mapToDouble(Map.Entry::getValue)
                .sum();
        double coverage = valid * 100.0 / expectedSlots;
        return new DailyEnergyMixSummary(date, expectedSlots, valid, coverage, status, sums, clean);
    }

    /** Removes malformed and conflicting data and deduplicates identical provider intervals. */
    private static List<GenerationSlot> validDistinctSlots(List<GenerationSlot> input) {
        Objects.requireNonNull(input, "input");
        Map<Instant, List<GenerationSlot>> byStart = new HashMap<>();
        for (GenerationSlot slot : input) {
            if (slot != null && slot.isValidHalfHourMix()) byStart.computeIfAbsent(slot.from().toInstant(), ignored -> new ArrayList<>()).add(slot);
        }
        List<GenerationSlot> unique = new ArrayList<>();
        for (List<GenerationSlot> sameStart : byStart.values()) {
            GenerationSlot first = sameStart.getFirst();
            if (sameStart.stream().allMatch(slot -> sameIntervalAndMix(first, slot))) unique.add(first);
        }
        unique.sort(Comparator.comparing(slot -> slot.from().toInstant()));
        boolean[] overlaps = new boolean[unique.size()];
        for (int i = 1; i < unique.size(); i++) {
            if (unique.get(i - 1).to().toInstant().isAfter(unique.get(i).from().toInstant())) {
                overlaps[i - 1] = true;
                overlaps[i] = true;
            }
        }
        List<GenerationSlot> result = new ArrayList<>();
        for (int i = 0; i < unique.size(); i++) if (!overlaps[i]) result.add(unique.get(i));
        return result;
    }

    private static boolean sameIntervalAndMix(GenerationSlot left, GenerationSlot right) {
        return left.from().toInstant().equals(right.from().toInstant())
                && left.to().toInstant().equals(right.to().toInstant())
                && left.fuelShare().equals(right.fuelShare());
    }
}
