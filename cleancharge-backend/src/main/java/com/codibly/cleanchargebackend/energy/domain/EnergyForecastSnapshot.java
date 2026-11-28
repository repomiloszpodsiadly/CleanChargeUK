package com.codibly.cleanchargebackend.energy.domain;

import com.codibly.cleanchargebackend.geography.domain.CiRegion;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Immutable normalized energy data for one region scope and half-open UTC range. */
public record EnergyForecastSnapshot(
        Integer regionId,
        EnergyDataSource source,
        Instant from,
        Instant to,
        int intervalMinutes,
        Instant asOf,
        ForecastFreshness freshness,
        EnergyMetricProvenance generationProvenance,
        EnergyMetricProvenance intensityProvenance,
        EnergyMetricCoverage generationCoverage,
        EnergyMetricCoverage intensityCoverage,
        List<ForecastSlot> slots
) {
    private static final int MAXIMUM_SLOTS_PER_SNAPSHOT = 150;

    public EnergyForecastSnapshot {
        if (regionId != null) CiRegion.fromId(regionId);
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(asOf, "asOf");
        Objects.requireNonNull(freshness, "freshness");
        Objects.requireNonNull(generationCoverage, "generationCoverage");
        Objects.requireNonNull(intensityCoverage, "intensityCoverage");
        slots = List.copyOf(Objects.requireNonNull(slots, "slots"));
        if (intervalMinutes != 30 || !to.isAfter(from) || from.getNano() != 0 || to.getNano() != 0
                || Math.floorMod(from.getEpochSecond(), 1800) != 0
                || Math.floorMod(to.getEpochSecond(), 1800) != 0) {
            throw new IllegalArgumentException("Forecast snapshot range must use aligned half-hour boundaries");
        }
        int expected = Math.toIntExact(Duration.between(from, to).toSeconds() / 1800);
        if (Duration.between(from, to).toSeconds() % 1800 != 0
                || expected > MAXIMUM_SLOTS_PER_SNAPSHOT || slots.size() > MAXIMUM_SLOTS_PER_SNAPSHOT
                || generationCoverage.expectedSlots() != expected || intensityCoverage.expectedSlots() != expected) {
            throw new IllegalArgumentException("Forecast metric coverage must match the snapshot range");
        }
        Set<Instant> starts = new HashSet<>();
        int generationCount = 0;
        int intensityCount = 0;
        Instant previous = null;
        for (ForecastSlot slot : slots) {
            Objects.requireNonNull(slot, "slot");
            if (slot.from().isBefore(from) || slot.to().isAfter(to) || (previous != null && !slot.from().isAfter(previous))
                    || !starts.add(slot.from())) {
                throw new IllegalArgumentException("Forecast slots must be unique, ordered and within the range");
            }
            previous = slot.from();
            if (slot.generation() != null) generationCount++;
            if (slot.carbonIntensity() != null) intensityCount++;
        }
        if (generationCoverage.validSlots() != generationCount || intensityCoverage.validSlots() != intensityCount) {
            throw new IllegalArgumentException("Forecast metric coverage counts must match the slots");
        }
        if ((generationCount > 0 && generationProvenance == null)
                || (intensityCount > 0 && intensityProvenance == null)) {
            throw new IllegalArgumentException("Usable forecast metrics require their own fetch provenance");
        }
    }

    public List<GenerationSlot> generationSlots() {
        return slots.stream().map(ForecastSlot::generation).filter(Objects::nonNull).toList();
    }

    public List<CarbonIntensitySlot> intensitySlots() {
        return slots.stream().map(ForecastSlot::carbonIntensity).filter(Objects::nonNull).toList();
    }

    public EnergyForecastSnapshot evaluatedAt(Instant evaluationTime, ForecastFreshness currentFreshness) {
        return new EnergyForecastSnapshot(regionId, source, from, to, intervalMinutes, evaluationTime,
                currentFreshness, generationProvenance, intensityProvenance, generationCoverage,
                intensityCoverage, slots);
    }
}
