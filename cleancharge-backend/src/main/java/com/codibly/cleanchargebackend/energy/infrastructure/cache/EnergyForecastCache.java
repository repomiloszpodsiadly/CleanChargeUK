package com.codibly.cleanchargebackend.energy.infrastructure.cache;

import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshot;
import com.codibly.cleanchargebackend.energy.domain.ForecastFreshness;
import com.codibly.cleanchargebackend.energy.infrastructure.resilience.ProviderOperationContext;
import com.codibly.cleanchargebackend.energy.infrastructure.metrics.EnergyMetrics;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.RemovalCause;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.function.Function;

/** Bounded normalized-snapshot cache with per-key single-flight refresh. */
@Component
public class EnergyForecastCache {

    private static final int MAXIMUM_CONFIGURED_ENTRIES = 96;
    private static final int MAXIMUM_CONFIGURED_IN_FLIGHT = 128;

    private final EnergyForecastCacheProperties properties;
    private final Clock clock;
    private final EnergyMetrics metrics;
    private final Cache<LoadKey, CacheEntry> snapshots;
    private final ConcurrentHashMap<LoadKey, Flight> inFlight = new ConcurrentHashMap<>();
    private final Semaphore inFlightCapacity;
    private final ThreadPoolExecutor loaderExecutor;

    @Autowired
    public EnergyForecastCache(EnergyForecastCacheProperties properties, Clock clock, EnergyMetrics metrics) {
        this.properties = properties;
        this.clock = clock;
        this.metrics = metrics;
        validate(properties);
        this.snapshots = Caffeine.newBuilder().maximumSize(properties.getMaximumEntries())
                .removalListener((LoadKey key, CacheEntry value, RemovalCause cause) -> {
                    if (cause.wasEvicted()) this.metrics.recordCacheEviction();
                }).build();
        this.inFlightCapacity = new Semaphore(properties.getMaximumInFlightKeys());
        AtomicInteger threadId = new AtomicInteger();
        ThreadFactory threads = task -> {
            Thread thread = new Thread(task, "energy-snapshot-load-" + threadId.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.loaderExecutor = new ThreadPoolExecutor(properties.getMaximumConcurrentLoads(),
                properties.getMaximumConcurrentLoads(), 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(properties.getMaximumInFlightKeys()), threads,
                new ThreadPoolExecutor.AbortPolicy());
    }

    public EnergyForecastCache(EnergyForecastCacheProperties properties, Clock clock) {
        this(properties, clock, EnergyMetrics.noop());
    }

    public EnergyForecastSnapshot getOrLoad(
            LoadKey key,
            Integer regionId,
            Instant asOf,
            Supplier<LoadedData> loader
    ) {
        validateScope(key, regionId);
        return getOrLoad(key, regionId, asOf, loader, false,
                result -> select(result.entry(), regionId, asOf, result.freshness()));
    }

    public Map<Integer, EnergyForecastSnapshot> getOrLoadRegionalBatch(
            LocalDate londonDate,
            Instant asOf,
            Supplier<LoadedData> loader
    ) {
        LoadKey key = new LoadKey(LoadScope.REGIONAL_BATCH, londonDate);
        return getOrLoad(key, null, asOf, loader, true,
                result -> selectAllRegional(result, asOf));
    }

    private <T> T getOrLoad(
            LoadKey key,
            Integer regionId,
            Instant asOf,
            Supplier<LoadedData> loader,
            boolean allRegional,
            Function<RefreshResult, T> projection
    ) {
        if (asOf == null || loader == null) throw new IllegalArgumentException("Energy cache request is incomplete");
        if (allRegional) {
            if (key == null || key.scope() != LoadScope.REGIONAL_BATCH || key.londonDate() == null) {
                throw new IllegalArgumentException("Regional batch cache key is incomplete");
            }
        } else {
            validateScope(key, regionId);
        }
        CacheEntry entry = snapshots.getIfPresent(key);
        Instant now = clock.instant();
        onInterleavingPoint(key, InterleavingPoint.AFTER_INITIAL_CACHE_LOOKUP);
        metrics.recordCacheLookup(isFresh(entry, now));
        if (isFresh(entry, now)) {
            return project(new RefreshResult(entry, ForecastFreshness.FRESH), projection);
        }
        if (!isStaleEligible(entry, now)) {
            if (entry != null) snapshots.asMap().remove(key, entry);
            entry = null;
        }

        Flight current = inFlight.get(key);
        if (current != null) {
            metrics.recordSingleFlightJoin();
            onInterleavingPoint(key, InterleavingPoint.AFTER_SINGLE_FLIGHT_JOIN);
            return await(current, projection);
        }
        if (!inFlightCapacity.tryAcquire()) {
            throw new DependencyUnavailableException("Energy forecast service is temporarily busy");
        }
        Instant deadline = clock.instant().plus(properties.getLogicalLoadTimeout());
        Flight mine = new Flight(deadline, entry);
        current = inFlight.putIfAbsent(key, mine);
        if (current != null) {
            inFlightCapacity.release();
            metrics.recordSingleFlightJoin();
            onInterleavingPoint(key, InterleavingPoint.AFTER_SINGLE_FLIGHT_JOIN);
            return await(current, projection);
        }

        onInterleavingPoint(key, InterleavingPoint.AFTER_FLIGHT_PUBLISHED);
        CacheEntry newest = snapshots.getIfPresent(key);
        if (isFresh(newest, clock.instant())) {
            finishFlight(key, mine, new RefreshResult(newest, ForecastFreshness.FRESH), null);
            return project(new RefreshResult(newest, ForecastFreshness.FRESH), projection);
        }
        if (isStaleEligible(newest, clock.instant())) mine.staleCandidate = newest;

        try {
            loaderExecutor.execute(() -> refresh(key, loader, mine));
        } catch (RejectedExecutionException exception) {
            finishFlight(key, mine, null,
                    new DependencyUnavailableException("Energy forecast service is temporarily busy", exception));
        }
        return await(mine, projection);
    }

    private void refresh(LoadKey key, Supplier<LoadedData> loader, Flight flight) {
        if (!clock.instant().isBefore(flight.deadline)) {
            finishDeadline(key, flight);
            return;
        }

        LoadedData loaded;
        try {
            try (ProviderOperationContext.Scope ignored = ProviderOperationContext.open(flight.deadline)) {
                loaded = loader.get();
            }
            validateLoadedData(key, loaded);
        } catch (DependencyUnavailableException exception) {
            finishFailure(key, flight, exception, true);
            return;
        } catch (Throwable exception) {
            finishFailure(key, flight, exception, false);
            return;
        }
        finishLoaded(key, flight, loaded);
    }

    private void finishLoaded(LoadKey key, Flight flight, LoadedData loaded) {
        synchronized (flight) {
            if (flight.future.isDone()) {
                cleanupFlight(key, flight);
                return;
            }
            if (!clock.instant().isBefore(flight.deadline)) {
                finishDeadlineLocked(key, flight);
                return;
            }

            try {
                CacheEntry refreshed = new CacheEntry(loaded, loaded.fetchedAt());
                if (loaded.hasUsableData()) snapshots.put(key, refreshed);
                finishFlightLocked(key, flight, new RefreshResult(refreshed, ForecastFreshness.FRESH), null);
            } catch (Throwable failure) {
                finishFlightLocked(key, flight, null, failure);
            }
        }
    }

    private void finishFailure(LoadKey key, Flight flight, Throwable failure, boolean allowStaleFallback) {
        synchronized (flight) {
            if (flight.future.isDone()) {
                cleanupFlight(key, flight);
                return;
            }
            if (!clock.instant().isBefore(flight.deadline)) {
                finishDeadlineLocked(key, flight);
                return;
            }
            RefreshResult stale = allowStaleFallback ? staleFallback(flight, clock.instant()) : null;
            finishFlightLocked(key, flight, stale, stale == null ? failure : null);
        }
    }

    private void finishDeadline(LoadKey key, Flight flight) {
        synchronized (flight) {
            if (flight.future.isDone()) {
                cleanupFlight(key, flight);
                return;
            }
            finishDeadlineLocked(key, flight);
        }
    }

    private void finishDeadlineLocked(LoadKey key, Flight flight) {
        RefreshResult stale = staleFallback(flight, clock.instant());
        finishFlightLocked(key, flight, stale, stale == null
                ? new DependencyUnavailableException("Energy forecast load exceeded its logical deadline")
                : null);
    }

    private void finishFlight(LoadKey key, Flight flight, RefreshResult result, Throwable failure) {
        synchronized (flight) {
            if (flight.future.isDone()) {
                cleanupFlight(key, flight);
                return;
            }
            finishFlightLocked(key, flight, result, failure);
        }
    }

    private void finishFlightLocked(LoadKey key, Flight flight, RefreshResult result, Throwable failure) {
        cleanupFlight(key, flight);
        if (result != null) flight.future.complete(result);
        else flight.future.completeExceptionally(failure);
    }

    private void cleanupFlight(LoadKey key, Flight flight) {
        onInterleavingPoint(key, InterleavingPoint.BEFORE_FLIGHT_CLEANUP);
        if (inFlight.remove(key, flight)) {
            inFlightCapacity.release();
            onInterleavingPoint(key, InterleavingPoint.AFTER_FLIGHT_CLEANUP);
        }
    }

    private RefreshResult staleFallback(Flight flight, Instant now) {
        return isStaleEligible(flight.staleCandidate, now)
                ? new RefreshResult(flight.staleCandidate, ForecastFreshness.STALE)
                : null;
    }

    private <T> T await(Flight flight, Function<RefreshResult, T> projection) {
        try {
            long remainingNanos = Duration.between(clock.instant(), flight.deadline).toNanos();
            if (remainingNanos <= 0) {
                completeDeadline(flight);
                return awaitCompleted(flight.future, projection);
            }
            RefreshResult result = flight.future.get(remainingNanos, TimeUnit.NANOSECONDS);
            return project(result, projection);
        } catch (TimeoutException exception) {
            completeDeadline(flight);
            return awaitCompleted(flight.future, projection);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new DependencyUnavailableException("Energy forecast request was interrupted", exception);
        } catch (ExecutionException exception) {
            throw rethrow(exception.getCause());
        }
    }

    private <T> T awaitCompleted(CompletableFuture<RefreshResult> future, Function<RefreshResult, T> projection) {
        try {
            RefreshResult result = future.get();
            return project(result, projection);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new DependencyUnavailableException("Energy forecast request was interrupted", exception);
        } catch (ExecutionException exception) {
            throw rethrow(exception.getCause());
        }
    }

    private <T> T project(RefreshResult result, Function<RefreshResult, T> projection) {
        T selected = projection.apply(result);
        if (result.freshness() == ForecastFreshness.STALE) metrics.recordStaleResponse();
        return selected;
    }

    private RuntimeException rethrow(Throwable cause) {
        if (cause instanceof RuntimeException runtimeException) return runtimeException;
        if (cause instanceof Error error) throw error;
        return new DependencyUnavailableException("Energy forecast service is unavailable", cause);
    }

    private void completeDeadline(Flight flight) {
        synchronized (flight) {
            if (flight.future.isDone()) return;
            RefreshResult stale = staleFallback(flight, clock.instant());
            if (stale != null) {
                flight.future.complete(stale);
            } else {
                flight.future.completeExceptionally(new DependencyUnavailableException(
                        "Energy forecast load exceeded its logical deadline"));
            }
        }
    }

    private EnergyForecastSnapshot select(CacheEntry entry, Integer regionId, Instant asOf, ForecastFreshness freshness) {
        EnergyForecastSnapshot snapshot = entry.loadedData().snapshotFor(regionId);
        if (freshness == ForecastFreshness.STALE
                && snapshot.generationCoverage().validSlots() == 0
                && snapshot.intensityCoverage().validSlots() == 0) {
            throw new DependencyUnavailableException("No recent energy forecast is available for the requested region");
        }
        return snapshot.evaluatedAt(asOf, freshness);
    }

    private Map<Integer, EnergyForecastSnapshot> selectAllRegional(RefreshResult result, Instant asOf) {
        if (result.freshness() == ForecastFreshness.STALE && !result.entry().loadedData().hasUsableData()) {
            throw new DependencyUnavailableException("No recent energy forecast is available for the requested regions");
        }
        Map<Integer, EnergyForecastSnapshot> selected = new TreeMap<>();
        result.entry().loadedData().snapshots().forEach((regionId, snapshot) ->
                selected.put(regionId, snapshot.evaluatedAt(asOf, result.freshness())));
        return Collections.unmodifiableMap(selected);
    }

    private boolean isFresh(CacheEntry entry, Instant now) {
        return entry != null && !now.isBefore(entry.fetchedAt())
                && Duration.between(entry.fetchedAt(), now).compareTo(properties.getFreshTtl()) < 0;
    }

    private boolean isStaleEligible(CacheEntry entry, Instant now) {
        return entry != null && !now.isBefore(entry.fetchedAt())
                && Duration.between(entry.fetchedAt(), now).compareTo(properties.getMaximumStaleAge()) <= 0;
    }

    private void validateScope(LoadKey key, Integer regionId) {
        if (key == null || key.londonDate() == null) throw new IllegalArgumentException("Energy cache key is incomplete");
        if (key.scope() == LoadScope.NATIONAL && regionId != null) {
            throw new IllegalArgumentException("National cache entry cannot be projected to a DNO region");
        }
        if (key.scope() == LoadScope.REGIONAL_BATCH) {
            if (regionId == null) throw new IllegalArgumentException("Regional batch cache requires a DNO region projection");
            CiRegion.fromId(regionId);
        }
    }

    private void validateLoadedData(LoadKey key, LoadedData loaded) {
        if (loaded == null) throw new IllegalArgumentException("Energy cache loader returned no snapshot");
        Set<Integer> expected = key.scope() == LoadScope.NATIONAL ? Set.of(0)
                : CiRegion.dnoRegions().stream().map(CiRegion::getId).collect(java.util.stream.Collectors.toSet());
        if (!loaded.snapshots().keySet().equals(expected)) {
            throw new IllegalArgumentException("Loaded energy snapshot does not match its cache scope");
        }
        loaded.snapshots().forEach((id, snapshot) -> {
            Integer expectedRegionId = id == 0 ? null : id;
            if (!java.util.Objects.equals(snapshot.regionId(), expectedRegionId)
                    || !snapshot.from().equals(key.londonDate().atStartOfDay(com.codibly.cleanchargebackend.shared.config.BusinessTimeConfiguration.BUSINESS_ZONE).toInstant())
                    || !snapshot.to().equals(key.londonDate().plusDays(3).atStartOfDay(com.codibly.cleanchargebackend.shared.config.BusinessTimeConfiguration.BUSINESS_ZONE).toInstant())) {
                throw new IllegalArgumentException("Loaded snapshot range or region does not match its cache key");
            }
        });
    }

    private void validate(EnergyForecastCacheProperties values) {
        Duration fresh = values.getFreshTtl();
        Duration stale = values.getMaximumStaleAge();
        if (fresh == null || stale == null || fresh.isZero() || fresh.isNegative()
                || stale.compareTo(fresh) < 0 || stale.compareTo(Duration.ofMinutes(60)) > 0
                || values.getLogicalLoadTimeout() == null || values.getLogicalLoadTimeout().isZero()
                || values.getLogicalLoadTimeout().isNegative()
                || values.getLogicalLoadTimeout().compareTo(Duration.ofSeconds(15)) > 0
                || values.getMaximumEntries() < 1
                || values.getMaximumEntries() > MAXIMUM_CONFIGURED_ENTRIES
                || values.getMaximumConcurrentLoads() < 1 || values.getMaximumConcurrentLoads() > 4
                || values.getMaximumInFlightKeys() < values.getMaximumConcurrentLoads()
                || values.getMaximumInFlightKeys() > MAXIMUM_CONFIGURED_IN_FLIGHT) {
            throw new IllegalArgumentException("Invalid bounded energy forecast cache configuration");
        }
    }

    @PreDestroy
    public void shutdown() {
        loaderExecutor.shutdownNow();
    }

    public enum LoadScope { NATIONAL, REGIONAL_BATCH }

    public record LoadKey(LoadScope scope, LocalDate londonDate) {}

    public record LoadedData(Map<Integer, EnergyForecastSnapshot> snapshots, Instant fetchedAt) {
        public LoadedData {
            snapshots = Map.copyOf(snapshots);
            if (fetchedAt == null || snapshots.isEmpty()) throw new IllegalArgumentException("Loaded energy data is incomplete");
        }

        public static LoadedData national(EnergyForecastSnapshot snapshot, Instant fetchedAt) {
            return new LoadedData(Map.of(0, snapshot), fetchedAt);
        }

        public static LoadedData regionalBatch(Map<Integer, EnergyForecastSnapshot> snapshots, Instant fetchedAt) {
            return new LoadedData(snapshots, fetchedAt);
        }

        public EnergyForecastSnapshot snapshotFor(Integer regionId) {
            int key = regionId == null ? 0 : regionId;
            EnergyForecastSnapshot snapshot = snapshots.get(key);
            if (snapshot == null) throw new IllegalArgumentException("Energy snapshot is unavailable for the requested scope");
            return snapshot;
        }

        public boolean hasUsableData() {
            return snapshots.values().stream().anyMatch(snapshot -> snapshot.generationCoverage().validSlots() > 0
                    || snapshot.intensityCoverage().validSlots() > 0);
        }
    }

    private record CacheEntry(LoadedData loadedData, Instant fetchedAt) {}
    private record RefreshResult(CacheEntry entry, ForecastFreshness freshness) {}
    private static final class Flight {
        private final CompletableFuture<RefreshResult> future = new CompletableFuture<>();
        private final Instant deadline;
        private volatile CacheEntry staleCandidate;
        private Flight(Instant deadline, CacheEntry staleCandidate) {
            this.deadline = deadline;
            this.staleCandidate = staleCandidate;
        }
    }

    long estimatedSize() {
        snapshots.cleanUp();
        return snapshots.estimatedSize();
    }

    int inFlightCount() {
        return inFlight.size();
    }

    int availableInFlightPermits() {
        return inFlightCapacity.availablePermits();
    }

    void onInterleavingPoint(LoadKey key, InterleavingPoint point) { }

    enum InterleavingPoint {
        AFTER_INITIAL_CACHE_LOOKUP, AFTER_FLIGHT_PUBLISHED, AFTER_SINGLE_FLIGHT_JOIN,
        BEFORE_FLIGHT_CLEANUP, AFTER_FLIGHT_CLEANUP
    }
}
