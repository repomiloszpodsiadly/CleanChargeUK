package com.codibly.cleanchargebackend.energy.application;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataSource;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshot;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshotFactory;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.RegionalEnergySlot;
import com.codibly.cleanchargebackend.energy.infrastructure.cache.EnergyForecastCache;
import com.codibly.cleanchargebackend.energy.infrastructure.metrics.EnergyMetrics;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.config.BusinessTimeConfiguration;
import com.codibly.cleanchargebackend.shared.exception.InvalidRequestException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shared normalized provider load for daily, planner and forecast consumers. */
@Service
public class EnergyForecastService {

    private final EnergyDataPort energyData;
    private final Clock clock;
    private final EnergyForecastCache cache;
    private final EnergyMetrics metrics;

    @Autowired
    public EnergyForecastService(EnergyDataPort energyData, Clock clock, EnergyForecastCache cache,
                                 EnergyMetrics metrics) {
        this.energyData = energyData;
        this.clock = clock;
        this.cache = cache;
        this.metrics = metrics;
    }

    public EnergyForecastService(EnergyDataPort energyData, Clock clock, EnergyForecastCache cache) {
        this(energyData, clock, cache, EnergyMetrics.noop());
    }

    public EnergyForecastSnapshot loadThreeLondonDays(Integer regionId, Instant asOf) {
        LocalDate today = asOf.atZone(BusinessTimeConfiguration.BUSINESS_ZONE).toLocalDate();
        Instant from = today.atStartOfDay(BusinessTimeConfiguration.BUSINESS_ZONE).toInstant();
        Instant to = today.plusDays(3).atStartOfDay(BusinessTimeConfiguration.BUSINESS_ZONE).toInstant();
        if (regionId == null) {
            return cache.getOrLoad(new EnergyForecastCache.LoadKey(EnergyForecastCache.LoadScope.NATIONAL, today),
                    null, asOf, () -> loadNational(from, to, asOf));
        }
        if (CiRegion.findById(regionId).isEmpty()) {
            throw new InvalidRequestException("regionId must identify a supported DNO region");
        }
        return cache.getOrLoad(new EnergyForecastCache.LoadKey(EnergyForecastCache.LoadScope.REGIONAL_BATCH, today),
                regionId, asOf, () -> loadRegionalBatch(from, to, asOf));
    }

    public Map<Integer, EnergyForecastSnapshot> loadRegionalForecastBatch(Instant asOf) {
        LocalDate today = asOf.atZone(BusinessTimeConfiguration.BUSINESS_ZONE).toLocalDate();
        Instant from = today.atStartOfDay(BusinessTimeConfiguration.BUSINESS_ZONE).toInstant();
        Instant to = today.plusDays(3).atStartOfDay(BusinessTimeConfiguration.BUSINESS_ZONE).toInstant();
        return cache.getOrLoadRegionalBatch(today, asOf, () -> loadRegionalBatch(from, to, asOf));
    }

    private EnergyForecastCache.LoadedData loadNational(Instant from, Instant to, Instant asOf) {
        List<GenerationSlot> generation = null;
        List<CarbonIntensitySlot> intensity = null;
        Instant generationFetchedAt = null;
        Instant intensityFetchedAt = null;
        com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException generationFailure = null;
        com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException intensityFailure = null;
        try {
            generation = energyData.getNationalGeneration(from, to);
            generationFetchedAt = clock.instant();
        } catch (com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException exception) {
            generationFailure = exception;
        }
        try {
            intensity = energyData.getNationalCarbonIntensity(from, to);
            intensityFetchedAt = clock.instant();
        } catch (com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException exception) {
            intensityFailure = exception;
        }
        if (generationFailure != null && intensityFailure != null) throw generationFailure;
        if (generationFailure != null && (intensity == null || intensity.isEmpty())) throw generationFailure;
        if (intensityFailure != null && (generation == null || generation.isEmpty())) throw intensityFailure;
        if (generation == null) generation = List.of();
        if (intensity == null) intensity = List.of();
        EnergyForecastSnapshot snapshot = EnergyForecastSnapshotFactory.create(null,
                EnergyDataSource.CARBON_INTENSITY_API, from, to, asOf,
                generationFetchedAt, generation, intensityFetchedAt, intensity);
        recordCoverage("national", snapshot);
        Instant fetchedAt = generationFetchedAt == null ? intensityFetchedAt
                : intensityFetchedAt == null || generationFetchedAt.isBefore(intensityFetchedAt)
                ? generationFetchedAt : intensityFetchedAt;
        return EnergyForecastCache.LoadedData.national(snapshot, fetchedAt);
    }

    private EnergyForecastCache.LoadedData loadRegionalBatch(Instant from, Instant to, Instant asOf) {
        List<RegionalEnergySlot> batch = energyData.getRegionalEnergyBatch(from, to);
        Instant fetchedAt = clock.instant();
        Map<Integer, EnergyForecastSnapshot> snapshots = new LinkedHashMap<>();
        for (CiRegion region : CiRegion.dnoRegions()) {
            List<RegionalEnergySlot> regional = batch.stream().filter(slot -> slot.regionId() == region.getId()).toList();
            List<GenerationSlot> generation = regional.stream().map(RegionalEnergySlot::generation)
                    .filter(java.util.Objects::nonNull).toList();
            List<CarbonIntensitySlot> intensity = regional.stream().map(RegionalEnergySlot::carbonIntensity)
                    .filter(java.util.Objects::nonNull).toList();
            snapshots.put(region.getId(), EnergyForecastSnapshotFactory.create(region.getId(),
                    EnergyDataSource.CARBON_INTENSITY_API, from, to, asOf,
                    fetchedAt, generation, fetchedAt, intensity));
            recordCoverage("regional", snapshots.get(region.getId()));
        }
        return EnergyForecastCache.LoadedData.regionalBatch(snapshots, fetchedAt);
    }

    private void recordCoverage(String scope, EnergyForecastSnapshot snapshot) {
        metrics.recordForecastCoverage(scope, "generation", snapshot.generationCoverage().coveragePercentage());
        metrics.recordForecastCoverage(scope, "intensity", snapshot.intensityCoverage().coveragePercentage());
    }
}
