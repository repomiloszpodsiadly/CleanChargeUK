package com.codibly.cleanchargebackend.energy.api.mapper;

import com.codibly.cleanchargebackend.energy.api.dto.CarbonIntensityValueDto;
import com.codibly.cleanchargebackend.energy.api.dto.EnergyForecastResponseDto;
import com.codibly.cleanchargebackend.energy.api.dto.EnergyForecastSlotDto;
import com.codibly.cleanchargebackend.energy.api.dto.EnergyForecastValuesDto;
import com.codibly.cleanchargebackend.energy.api.dto.ForecastMetricMetadataDto;
import com.codibly.cleanchargebackend.energy.api.dto.RegionalEnergyForecastBatchDto;
import com.codibly.cleanchargebackend.energy.api.dto.RegionalEnergyForecastDto;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshot;
import com.codibly.cleanchargebackend.energy.domain.EnergyMetricCoverage;
import com.codibly.cleanchargebackend.energy.domain.EnergyMetricProvenance;
import com.codibly.cleanchargebackend.energy.domain.ForecastSlot;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Maps normalized snapshots onto the public, bounded half-hour timeline. */
public final class EnergyForecastApiMapper {

    private static final int SLOT_SECONDS = 30 * 60;
    private static final int HORIZON_SECONDS = 48 * 60 * 60;

    private EnergyForecastApiMapper() {}

    public static EnergyForecastResponseDto toTimeline(EnergyForecastSnapshot snapshot) {
        TimelineRange range = range(snapshot.asOf());
        List<EnergyForecastSlotDto> slots = new ArrayList<>(range.expectedSlots());
        Map<Instant, ForecastSlot> byStart = index(snapshot);
        int generationCount = 0;
        int intensityCount = 0;
        for (Instant from : range.starts()) {
            ForecastSlot source = byStart.get(from);
            var generation = source == null ? null : source.generation();
            CarbonIntensitySlot intensity = source == null ? null : source.carbonIntensity();
            if (generation != null) generationCount++;
            if (intensity != null) intensityCount++;
            slots.add(new EnergyForecastSlotDto(from, from.plusSeconds(SLOT_SECONDS),
                    generation == null ? null : generation.cleanEnergyPercentage(),
                    intensity == null ? null : intensity(intensity)));
        }
        return new EnergyForecastResponseDto(snapshot.regionId(), source(snapshot), snapshot.asOf(), range.from(),
                range.to(), 30, metadata(range.expectedSlots(), generationCount,
                snapshot.generationProvenance(), snapshot), metadata(range.expectedSlots(), intensityCount,
                snapshot.intensityProvenance(), snapshot), slots);
    }

    public static RegionalEnergyForecastBatchDto toRegionalBatch(Map<Integer, EnergyForecastSnapshot> snapshots) {
        Map<Integer, EnergyForecastSnapshot> ordered = new TreeMap<>(snapshots);
        List<Integer> expectedIds = CiRegion.dnoRegions().stream().map(CiRegion::getId).toList();
        if (!ordered.keySet().equals(new java.util.TreeSet<>(expectedIds))) {
            throw new IllegalArgumentException("Regional forecast must contain all 14 DNO regions");
        }
        Instant asOf = ordered.get(expectedIds.getFirst()).asOf();
        TimelineRange range = range(asOf);
        List<Instant> timeline = range.starts();
        List<RegionalEnergyForecastDto> regions = new ArrayList<>(expectedIds.size());
        for (Integer regionId : expectedIds) {
            EnergyForecastSnapshot snapshot = ordered.get(regionId);
            if (snapshot.regionId() == null || !snapshot.regionId().equals(regionId) || !snapshot.asOf().equals(asOf)) {
                throw new IllegalArgumentException("Regional forecast snapshots must share scope and evaluation time");
            }
            Map<Instant, ForecastSlot> byStart = index(snapshot);
            List<EnergyForecastValuesDto> values = new ArrayList<>(range.expectedSlots());
            int generationCount = 0;
            int intensityCount = 0;
            for (Instant from : timeline) {
                ForecastSlot source = byStart.get(from);
                var generation = source == null ? null : source.generation();
                CarbonIntensitySlot intensity = source == null ? null : source.carbonIntensity();
                if (generation != null) generationCount++;
                if (intensity != null) intensityCount++;
                values.add(new EnergyForecastValuesDto(generation == null ? null : generation.cleanEnergyPercentage(),
                        intensity == null ? null : intensity(intensity)));
            }
            regions.add(new RegionalEnergyForecastDto(regionId,
                    metadata(range.expectedSlots(), generationCount, snapshot.generationProvenance(), snapshot),
                    metadata(range.expectedSlots(), intensityCount, snapshot.intensityProvenance(), snapshot), values));
        }
        return new RegionalEnergyForecastBatchDto(source(ordered.get(expectedIds.getFirst())), asOf,
                range.from(), range.to(), 30, timeline, regions);
    }

    private static Map<Instant, ForecastSlot> index(EnergyForecastSnapshot snapshot) {
        Map<Instant, ForecastSlot> byStart = new HashMap<>();
        snapshot.slots().forEach(slot -> byStart.put(slot.from(), slot));
        return byStart;
    }

    private static ForecastMetricMetadataDto metadata(int expected, int valid, EnergyMetricProvenance provenance,
                                                       EnergyForecastSnapshot snapshot) {
        EnergyMetricCoverage coverage = EnergyMetricCoverage.of(expected, valid);
        return new ForecastMetricMetadataDto(coverage.expectedSlots(), coverage.validSlots(),
                coverage.coveragePercentage(), coverage.status(),
                provenance == null ? null : provenance.fetchedAt(),
                provenance == null ? null : provenance.publishedAt(),
                provenance == null ? null : snapshot.freshness());
    }

    private static CarbonIntensityValueDto intensity(CarbonIntensitySlot slot) {
        return new CarbonIntensityValueDto(slot.forecast(), slot.actual(), "gCO2/kWh");
    }

    private static String source(EnergyForecastSnapshot snapshot) {
        return snapshot.source().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }

    private static TimelineRange range(Instant asOf) {
        Instant firstBoundary = Instant.ofEpochSecond(Math.floorDiv(asOf.getEpochSecond(), SLOT_SECONDS) * SLOT_SECONDS);
        if (firstBoundary.isBefore(asOf)) firstBoundary = firstBoundary.plusSeconds(SLOT_SECONDS);
        Instant horizonEnd = asOf.plusSeconds(HORIZON_SECONDS);
        Instant endBoundary = Instant.ofEpochSecond(Math.floorDiv(horizonEnd.getEpochSecond(), SLOT_SECONDS) * SLOT_SECONDS);
        int expected = Math.toIntExact(Duration.between(firstBoundary, endBoundary).toSeconds() / SLOT_SECONDS);
        if (expected < 1 || expected > 96) throw new IllegalArgumentException("Forecast timeline range is invalid");
        List<Instant> starts = new ArrayList<>(expected);
        for (int index = 0; index < expected; index++) starts.add(firstBoundary.plusSeconds((long) index * SLOT_SECONDS));
        return new TimelineRange(firstBoundary, endBoundary, List.copyOf(starts));
    }

    private record TimelineRange(Instant from, Instant to, List<Instant> starts) {
        int expectedSlots() { return starts.size(); }
    }
}
