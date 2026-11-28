package com.codibly.cleanchargebackend.energy.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Pure normalization and UTC join for independently fetched energy metrics. */
public final class EnergyForecastSnapshotFactory {

    private EnergyForecastSnapshotFactory() {}

    public static EnergyForecastSnapshot create(
            Integer regionId,
            EnergyDataSource source,
            Instant from,
            Instant to,
            Instant asOf,
            Instant generationFetchedAt,
            List<GenerationSlot> generationSlots,
            Instant intensityFetchedAt,
            List<CarbonIntensitySlot> intensitySlots
    ) {
        GenerationSlotPolicy.Result generation = GenerationSlotPolicy.normalize(generationSlots, from, to);
        CarbonIntensitySlotPolicy.Result intensity = CarbonIntensitySlotPolicy.normalize(intensitySlots, from, to);
        int expected = Math.toIntExact(Duration.between(from, to).toSeconds() / 1800);

        Map<Instant, Pair> byStart = new TreeMap<>();
        generation.slots().forEach(slot -> byStart.computeIfAbsent(slot.from().toInstant(), ignored -> new Pair())
                .generation = slot);
        intensity.slots().forEach(slot -> byStart.computeIfAbsent(slot.from(), ignored -> new Pair())
                .intensity = slot);
        List<ForecastSlot> slots = new ArrayList<>(byStart.size());
        for (Map.Entry<Instant, Pair> entry : byStart.entrySet()) {
            Instant slotFrom = entry.getKey();
            Pair pair = entry.getValue();
            slots.add(new ForecastSlot(slotFrom, slotFrom.plusSeconds(1800), pair.generation, pair.intensity));
        }
        return new EnergyForecastSnapshot(regionId, source, from, to, 30, asOf,
                ForecastFreshness.FRESH,
                generationFetchedAt == null ? null : new EnergyMetricProvenance(generationFetchedAt, null),
                intensityFetchedAt == null ? null : new EnergyMetricProvenance(intensityFetchedAt, null),
                EnergyMetricCoverage.of(expected, generation.slots().size()),
                EnergyMetricCoverage.of(expected, intensity.slots().size()), slots);
    }

    private static final class Pair {
        private GenerationSlot generation;
        private CarbonIntensitySlot intensity;
    }
}
