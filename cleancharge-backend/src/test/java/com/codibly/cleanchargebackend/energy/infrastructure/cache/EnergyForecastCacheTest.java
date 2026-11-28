package com.codibly.cleanchargebackend.energy.infrastructure.cache;

import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataSource;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshot;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshotFactory;
import com.codibly.cleanchargebackend.energy.domain.ForecastFreshness;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.infrastructure.metrics.EnergyMetrics;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.function.BiConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnergyForecastCacheTest {

    private final List<EnergyForecastCache> caches = new ArrayList<>();

    @AfterEach
    void closeCaches() { caches.forEach(EnergyForecastCache::shutdown); }

    @Test
    void cachesFreshSnapshotAndKeepsOriginalFetchTimeAtExactTtlBoundary() {
        Instant start = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(start);
        EnergyForecastCache cache = cache(clock, new EnergyForecastCacheProperties());
        var key = nationalKey(LocalDate.parse("2025-01-01"));
        AtomicInteger loads = new AtomicInteger();

        var first = cache.getOrLoad(key, null, start, () -> {
            loads.incrementAndGet();
            return nationalData(LocalDate.parse("2025-01-01"), start, List.of(slot(start)));
        });
        clock.set(start.plus(Duration.ofMinutes(1)));
        var hit = cache.getOrLoad(key, null, clock.instant(), () -> {
            loads.incrementAndGet();
            return nationalData(LocalDate.parse("2025-01-01"), clock.instant(), List.of(slot(start)));
        });

        assertThat(loads).hasValue(1);
        assertThat(hit.asOf()).isEqualTo(clock.instant());
        assertThat(hit.generationProvenance().fetchedAt()).isEqualTo(start);
        assertThat(hit.freshness()).isEqualTo(ForecastFreshness.FRESH);

        clock.set(start.plus(Duration.ofMinutes(5)));
        var boundary = cache.getOrLoad(key, null, clock.instant(), () -> {
            loads.incrementAndGet();
            return nationalData(LocalDate.parse("2025-01-01"), clock.instant(), List.of(slot(start)));
        });
        assertThat(loads).hasValue(2);
        assertThat(boundary.generationProvenance().fetchedAt()).isEqualTo(clock.instant());
    }

    @Test
    void recordsCacheMissThenFreshHit() {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        var registry = new SimpleMeterRegistry();
        EnergyForecastCache cache = cache(clock, new EnergyForecastCacheProperties(), new EnergyMetrics(registry));
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = nationalKey(date);

        cache.getOrLoad(key, null, now, () -> nationalData(date, now, List.of(slot(now))));
        cache.getOrLoad(key, null, now, () -> { throw new AssertionError("fresh hit invoked provider loader"); });

        assertThat(registry.get("cleancharge.energy.cache.lookups").tag("result", "miss").counter().count())
                .isEqualTo(1);
        assertThat(registry.get("cleancharge.energy.cache.lookups").tag("result", "hit").counter().count())
                .isEqualTo(1);
    }

    @Test
    void staleFallbackRetainsOriginalProvenanceThroughTheExactSixtyMinuteBoundary() {
        Instant fetchedAt = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(fetchedAt);
        EnergyForecastCache cache = cache(clock, new EnergyForecastCacheProperties());
        var key = nationalKey(LocalDate.parse("2025-01-01"));
        cache.getOrLoad(key, null, fetchedAt,
                () -> nationalData(LocalDate.parse("2025-01-01"), fetchedAt, List.of(slot(fetchedAt))));

        clock.set(fetchedAt.plus(Duration.ofMinutes(60)));
        var stale = cache.getOrLoad(key, null, clock.instant(), () -> {
            throw new DependencyUnavailableException("NESO unavailable");
        });

        assertThat(stale.freshness()).isEqualTo(ForecastFreshness.STALE);
        assertThat(stale.generationProvenance().fetchedAt()).isEqualTo(fetchedAt);
        assertThatThrownBy(() -> {
            clock.set(fetchedAt.plus(Duration.ofMinutes(60)).plusMillis(1));
            cache.getOrLoad(key, null, clock.instant(), () -> {
                throw new DependencyUnavailableException("NESO unavailable");
            });
        }).isInstanceOf(DependencyUnavailableException.class);
    }

    @Test
    void rejectsMaximumStaleAgeAboveOneHourAndAcceptsShorterConfiguration() {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        EnergyForecastCacheProperties shorter = new EnergyForecastCacheProperties();
        shorter.setMaximumStaleAge(Duration.ofMinutes(30));
        cache(clock, shorter);

        EnergyForecastCacheProperties tooLong = new EnergyForecastCacheProperties();
        tooLong.setMaximumStaleAge(Duration.ofMinutes(60).plusMillis(1));
        assertThatThrownBy(() -> new EnergyForecastCache(tooLong, clock))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid bounded energy forecast cache configuration");
    }

    @Test
    void staleRegionalFallbackRequiresUsableDataForTheSelectedRegion() {
        Instant fetchedAt = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(fetchedAt);
        EnergyForecastCache cache = cache(clock, new EnergyForecastCacheProperties());
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = new EnergyForecastCache.LoadKey(EnergyForecastCache.LoadScope.REGIONAL_BATCH, date);
        cache.getOrLoad(key, 1, fetchedAt, () -> regionalBatchWithDataOnlyFor(date, fetchedAt, 1));

        clock.set(fetchedAt.plus(Duration.ofMinutes(5)));
        assertThatThrownBy(() -> cache.getOrLoad(key, 13, clock.instant(), () -> {
            throw new DependencyUnavailableException("NESO unavailable");
        })).isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("requested region");
    }

    @Test
    void corruptedRegionalRefreshUsesTheEligibleCachedSnapshotAndKeepsItsFetchTime() {
        Instant fetchedAt = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(fetchedAt);
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = new EnergyForecastCache.LoadKey(EnergyForecastCache.LoadScope.REGIONAL_BATCH, date);
        EnergyForecastCache cache = cache(clock, new EnergyForecastCacheProperties());
        cache.getOrLoad(key, 13, fetchedAt, () -> regionalBatchWithDataOnlyFor(date, fetchedAt, 13));

        clock.set(fetchedAt.plus(Duration.ofMinutes(5)));
        var stale = cache.getOrLoad(key, 13, clock.instant(), () -> {
            throw new DependencyUnavailableException("corrupted Carbon Intensity regional batch");
        });

        assertThat(stale.freshness()).isEqualTo(ForecastFreshness.STALE);
        assertThat(stale.generationCoverage().validSlots()).isEqualTo(144);
        assertThat(stale.generationProvenance().fetchedAt()).isEqualTo(fetchedAt);
    }

    @Test
    void aValidPartialRefreshReplacesRatherThanBorrowsOlderSlots() {
        Instant fetchedAt = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(fetchedAt);
        EnergyForecastCache cache = cache(clock, new EnergyForecastCacheProperties());
        var key = nationalKey(LocalDate.parse("2025-01-01"));
        List<GenerationSlot> complete = slots(LocalDate.parse("2025-01-01"));
        var first = cache.getOrLoad(key, null, fetchedAt,
                () -> nationalData(LocalDate.parse("2025-01-01"), fetchedAt, complete));
        assertThat(first.generationCoverage().validSlots()).isEqualTo(144);

        clock.set(fetchedAt.plus(Duration.ofMinutes(5)));
        var partial = cache.getOrLoad(key, null, clock.instant(),
                () -> nationalData(LocalDate.parse("2025-01-01"), clock.instant(), List.of(complete.getFirst())));

        assertThat(partial.generationCoverage().validSlots()).isEqualTo(1);
        assertThat(partial.generationCoverage().status().name()).isEqualTo("PARTIAL");
        assertThat(partial.generationProvenance().fetchedAt()).isEqualTo(clock.instant());
    }

    @Test
    void validEmptyRefreshDoesNotEraseLastKnownGoodSnapshot() {
        Instant fetchedAt = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(fetchedAt);
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = nationalKey(date);
        EnergyForecastCache cache = cache(clock, new EnergyForecastCacheProperties());
        cache.getOrLoad(key, null, fetchedAt, () -> nationalData(date, fetchedAt,
                List.of(slot(fetchedAt), slot(fetchedAt.plus(Duration.ofMinutes(30))))));

        clock.set(fetchedAt.plus(Duration.ofMinutes(5)));
        var empty = cache.getOrLoad(key, null, clock.instant(), () -> nationalData(date, clock.instant(), List.of()));
        assertThat(empty.generationCoverage().validSlots()).isZero();
        assertThat(empty.freshness()).isEqualTo(ForecastFreshness.FRESH);

        // This immediate stale refresh must not join the just-completed empty flight.
        var stale = cache.getOrLoad(key, null, clock.instant(), () -> {
            throw new DependencyUnavailableException("NESO unavailable");
        });
        assertThat(stale.generationCoverage().validSlots()).isEqualTo(2);
        assertThat(stale.freshness()).isEqualTo(ForecastFreshness.STALE);
        assertThat(stale.generationProvenance().fetchedAt()).isEqualTo(fetchedAt);
    }

    @Test
    void twentyConcurrentIdenticalMissesShareOneLoadAndFailureIsRemovedForRecovery() throws Exception {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        var registry = new SimpleMeterRegistry();
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = nationalKey(date);
        var recoveryKey = nationalKey(date.plusDays(1));
        EnergyForecastCacheProperties properties = new EnergyForecastCacheProperties();
        CountDownLatch sharedFlightCleaned = new CountDownLatch(1);
        EnergyForecastCache cache = cache(clock, properties, new EnergyMetrics(registry),
                (observedKey, point) -> {
                    if (point != EnergyForecastCache.InterleavingPoint.AFTER_FLIGHT_CLEANUP) return;
                    if (key.equals(observedKey)) sharedFlightCleaned.countDown();
                });
        AtomicInteger loads = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService callers = Executors.newFixedThreadPool(20);
        try {
            List<Future<EnergyForecastSnapshot>> results = IntStream.range(0, 20).mapToObj(ignored ->
                    callers.submit(() -> cache.getOrLoad(key, null, now, () -> {
                        loads.incrementAndGet();
                        started.countDown();
                        await(release);
                        return nationalData(date, now, List.of(slot(now)));
                    }))).toList();
            assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
            release.countDown();
            for (Future<EnergyForecastSnapshot> result : results) assertThat(result.get(3, TimeUnit.SECONDS).freshness())
                    .isEqualTo(ForecastFreshness.FRESH);
            assertThat(loads).hasValue(1);
            assertThat(sharedFlightCleaned.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(cache.inFlightCount()).isZero();
            assertThat(registry.get("cleancharge.energy.cache.singleflight").tag("result", "joined")
                    .counter().count()).isGreaterThanOrEqualTo(1);
        } finally {
            release.countDown();
            callers.shutdownNow();
        }

        assertThatThrownBy(() -> cache.getOrLoad(recoveryKey, null, now, () -> {
            throw new DependencyUnavailableException("temporary provider failure");
        })).isInstanceOf(DependencyUnavailableException.class);
        assertThat(cache.inFlightCount()).isZero();
        assertThat(cache.availableInFlightPermits()).isEqualTo(properties.getMaximumInFlightKeys());
        // Retrying immediately after failure must start a new load, not join the failed flight.
        var recovered = cache.getOrLoad(recoveryKey, null, now,
                () -> nationalData(date.plusDays(1), now, List.of(slotAtNoon(date.plusDays(1)))));
        assertThat(recovered.generationCoverage().validSlots()).isEqualTo(1);
    }

    @Test
    void failedOutcomeIsNotDeliveredUntilTheFlightIsRemovedAndItsPermitReleased() throws Exception {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = nationalKey(date);
        CountDownLatch cleanupStarted = new CountDownLatch(1);
        CountDownLatch releaseCleanup = new CountDownLatch(1);
        EnergyForecastCacheProperties properties = new EnergyForecastCacheProperties();
        EnergyForecastCache cache = cache(clock, properties, EnergyMetrics.noop(), (observedKey, point) -> {
            if (key.equals(observedKey) && point == EnergyForecastCache.InterleavingPoint.BEFORE_FLIGHT_CLEANUP) {
                cleanupStarted.countDown();
                await(releaseCleanup);
            }
        });
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<Throwable> result = caller.submit(() -> {
                try {
                    cache.getOrLoad(key, null, now, () -> {
                        throw new DependencyUnavailableException("temporary provider failure");
                    });
                    return null;
                } catch (Throwable failure) {
                    return failure;
                }
            });

            assertThat(cleanupStarted.await(3, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> result.get(100, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            assertThat(cache.inFlightCount()).isEqualTo(1);
            assertThat(cache.availableInFlightPermits()).isEqualTo(properties.getMaximumInFlightKeys() - 1);

            releaseCleanup.countDown();
            assertThat(result.get(3, TimeUnit.SECONDS)).isInstanceOf(DependencyUnavailableException.class);
            assertThat(cache.inFlightCount()).isZero();
            assertThat(cache.availableInFlightPermits()).isEqualTo(properties.getMaximumInFlightKeys());
        } finally {
            releaseCleanup.countDown();
            caller.shutdownNow();
        }
    }

    @Test
    void callerDeadlineDoesNotReleaseAnActiveFlightOrPublishItsLateResult() throws Exception {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = nationalKey(date);
        EnergyForecastCacheProperties properties = new EnergyForecastCacheProperties();
        properties.setLogicalLoadTimeout(Duration.ofMillis(200));
        CountDownLatch loaderStarted = new CountDownLatch(1);
        CountDownLatch releaseLoader = new CountDownLatch(1);
        CountDownLatch flightCleaned = new CountDownLatch(1);
        AtomicInteger loads = new AtomicInteger();
        EnergyForecastCache cache = cache(clock, properties, EnergyMetrics.noop(), (observedKey, point) -> {
            if (key.equals(observedKey) && point == EnergyForecastCache.InterleavingPoint.AFTER_FLIGHT_CLEANUP) {
                flightCleaned.countDown();
            }
        });
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            Future<EnergyForecastSnapshot> timedOutCaller = callers.submit(() -> cache.getOrLoad(key, null, now, () -> {
                loads.incrementAndGet();
                loaderStarted.countDown();
                await(releaseLoader, 10);
                return nationalData(date, now, List.of(slot(now)));
            }));
            assertThat(loaderStarted.await(3, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> timedOutCaller.get(3, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(DependencyUnavailableException.class);

            assertThat(cache.inFlightCount()).isEqualTo(1);
            assertThat(cache.availableInFlightPermits()).isEqualTo(properties.getMaximumInFlightKeys() - 1);
            assertThatThrownBy(() -> cache.getOrLoad(key, null, now, () -> {
                loads.incrementAndGet();
                return nationalData(date, now, List.of(slot(now)));
            })).isInstanceOf(DependencyUnavailableException.class);
            assertThat(loads).hasValue(1);

            releaseLoader.countDown();
            assertThat(flightCleaned.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(cache.inFlightCount()).isZero();
            assertThat(cache.availableInFlightPermits()).isEqualTo(properties.getMaximumInFlightKeys());

            var recovered = cache.getOrLoad(key, null, now, () -> {
                loads.incrementAndGet();
                return nationalData(date, now, List.of(slot(now), slot(now.plus(Duration.ofMinutes(30)))));
            });
            assertThat(loads).hasValue(2);
            assertThat(recovered.generationCoverage().validSlots()).isEqualTo(2);
        } finally {
            releaseLoader.countDown();
            callers.shutdownNow();
        }
    }

    @Test
    void freshPublicationCompletesAFlightJoinedBetweenItsSecondLookupAndFastReturn() throws Exception {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = nationalKey(date);
        MutableClock clock = new MutableClock(now);
        EnergyForecastCacheProperties properties = new EnergyForecastCacheProperties();
        var registry = new SimpleMeterRegistry();
        CountDownLatch priorLoadStarted = new CountDownLatch(1);
        CountDownLatch releasePriorLoad = new CountDownLatch(1);
        CountDownLatch ownerInitialLookup = new CountDownLatch(1);
        CountDownLatch releaseOwnerInitialLookup = new CountDownLatch(1);
        CountDownLatch joinerInitialLookup = new CountDownLatch(1);
        CountDownLatch releaseJoinerInitialLookup = new CountDownLatch(1);
        CountDownLatch ownerFlightPublished = new CountDownLatch(1);
        CountDownLatch releaseOwnerSecondLookup = new CountDownLatch(1);
        CountDownLatch joinerJoined = new CountDownLatch(1);
        AtomicInteger loads = new AtomicInteger();
        EnergyForecastCache cache = cache(clock, properties, new EnergyMetrics(registry), (observedKey, point) -> {
            if (!key.equals(observedKey)) return;
            String threadName = Thread.currentThread().getName();
            if (point == EnergyForecastCache.InterleavingPoint.AFTER_INITIAL_CACHE_LOOKUP) {
                if (threadName.equals("race-owner")) {
                    ownerInitialLookup.countDown();
                    await(releaseOwnerInitialLookup, 10);
                } else if (threadName.equals("race-joiner")) {
                    joinerInitialLookup.countDown();
                    await(releaseJoinerInitialLookup, 10);
                }
            } else if (point == EnergyForecastCache.InterleavingPoint.AFTER_FLIGHT_PUBLISHED
                    && threadName.equals("race-owner")) {
                ownerFlightPublished.countDown();
                await(releaseOwnerSecondLookup, 10);
            } else if (point == EnergyForecastCache.InterleavingPoint.AFTER_SINGLE_FLIGHT_JOIN
                    && threadName.equals("race-joiner")) {
                joinerJoined.countDown();
            }
        });
        ExecutorService callers = Executors.newFixedThreadPool(3);
        try {
            Future<EnergyForecastSnapshot> prior = callers.submit(() -> {
                Thread.currentThread().setName("prior-flight");
                return cache.getOrLoad(key, null, now, () -> {
                    loads.incrementAndGet();
                    priorLoadStarted.countDown();
                    await(releasePriorLoad, 10);
                    return nationalData(date, now, List.of(slot(now)));
                });
            });
            assertThat(priorLoadStarted.await(5, TimeUnit.SECONDS)).isTrue();

            Future<EnergyForecastSnapshot> owner = callers.submit(() -> {
                Thread.currentThread().setName("race-owner");
                return cache.getOrLoad(key, null, now, () -> {
                    loads.incrementAndGet();
                    throw new AssertionError("Fast-return owner must not load after fresh data is published");
                });
            });
            assertThat(ownerInitialLookup.await(5, TimeUnit.SECONDS)).isTrue();

            Future<EnergyForecastSnapshot> joiner = callers.submit(() -> {
                Thread.currentThread().setName("race-joiner");
                return cache.getOrLoad(key, null, now, () -> {
                    loads.incrementAndGet();
                    throw new AssertionError("Joined caller must share the already published snapshot");
                });
            });
            assertThat(joinerInitialLookup.await(5, TimeUnit.SECONDS)).isTrue();

            releasePriorLoad.countDown();
            assertThat(prior.get(5, TimeUnit.SECONDS).freshness()).isEqualTo(ForecastFreshness.FRESH);
            releaseOwnerInitialLookup.countDown();
            assertThat(ownerFlightPublished.await(5, TimeUnit.SECONDS)).isTrue();
            releaseJoinerInitialLookup.countDown();
            assertThat(joinerJoined.await(5, TimeUnit.SECONDS)).isTrue();
            releaseOwnerSecondLookup.countDown();

            assertThat(owner.get(5, TimeUnit.SECONDS).generationProvenance().fetchedAt()).isEqualTo(now);
            assertThat(joiner.get(5, TimeUnit.SECONDS).generationProvenance().fetchedAt()).isEqualTo(now);
            assertThat(loads).hasValue(1);
            assertThat(registry.get("cleancharge.energy.cache.singleflight").tag("result", "joined")
                    .counter().count()).isEqualTo(1);
            assertThat(cache.inFlightCount()).isZero();
            assertThat(cache.availableInFlightPermits()).isEqualTo(properties.getMaximumInFlightKeys());
        } finally {
            releasePriorLoad.countDown();
            releaseOwnerInitialLookup.countDown();
            releaseJoinerInitialLookup.countDown();
            releaseOwnerSecondLookup.countDown();
            callers.shutdownNow();
        }
    }

    @Test
    void expiredObservedEntryCannotRemoveANewerConcurrentlyPublishedSnapshot() throws Exception {
        Instant fetchedAt = Instant.parse("2025-01-01T12:00:00Z");
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = nationalKey(date);
        MutableClock clock = new MutableClock(fetchedAt);
        EnergyForecastCacheProperties properties = new EnergyForecastCacheProperties();
        CountDownLatch expiredEntryObserved = new CountDownLatch(1);
        CountDownLatch releaseExpiredObserver = new CountDownLatch(1);
        CountDownLatch refreshStarted = new CountDownLatch(1);
        CountDownLatch releaseRefresh = new CountDownLatch(1);
        AtomicInteger loads = new AtomicInteger();
        EnergyForecastCache cache = cache(clock, properties, EnergyMetrics.noop(), (observedKey, point) -> {
            if (key.equals(observedKey)
                    && point == EnergyForecastCache.InterleavingPoint.AFTER_INITIAL_CACHE_LOOKUP
                    && Thread.currentThread().getName().equals("expired-observer")) {
                expiredEntryObserved.countDown();
                await(releaseExpiredObserver, 10);
            }
        });
        cache.getOrLoad(key, null, fetchedAt, () -> {
            loads.incrementAndGet();
            return nationalData(date, fetchedAt, List.of(slot(fetchedAt)));
        });
        clock.set(fetchedAt.plus(Duration.ofMinutes(60)).plusMillis(1));

        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            Future<EnergyForecastSnapshot> observer = callers.submit(() -> {
                Thread.currentThread().setName("expired-observer");
                return cache.getOrLoad(key, null, clock.instant(), () -> {
                    loads.incrementAndGet();
                    return nationalData(date, clock.instant(), List.of(slotAtNoon(date)));
                });
            });
            assertThat(expiredEntryObserved.await(5, TimeUnit.SECONDS)).isTrue();

            Future<EnergyForecastSnapshot> publisher = callers.submit(() -> {
                Thread.currentThread().setName("new-snapshot-publisher");
                return cache.getOrLoad(key, null, clock.instant(), () -> {
                    loads.incrementAndGet();
                    refreshStarted.countDown();
                    await(releaseRefresh, 10);
                    return nationalData(date, clock.instant(), List.of(slotAtNoon(date)));
                });
            });
            assertThat(refreshStarted.await(5, TimeUnit.SECONDS)).isTrue();
            releaseRefresh.countDown();
            Instant newFetchTime = publisher.get(5, TimeUnit.SECONDS).generationProvenance().fetchedAt();
            releaseExpiredObserver.countDown();

            assertThat(observer.get(5, TimeUnit.SECONDS).generationProvenance().fetchedAt()).isEqualTo(newFetchTime);
            assertThat(loads).hasValue(2);
            assertThat(cache.inFlightCount()).isZero();
            assertThat(cache.availableInFlightPermits()).isEqualTo(properties.getMaximumInFlightKeys());
        } finally {
            releaseExpiredObserver.countDown();
            releaseRefresh.countDown();
            callers.shutdownNow();
        }
    }

    @Test
    void regionalBatchSnapshotIsReusableByAnySelectedRegionWithoutAnotherFetch() {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        EnergyForecastCache cache = cache(clock, new EnergyForecastCacheProperties());
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = new EnergyForecastCache.LoadKey(EnergyForecastCache.LoadScope.REGIONAL_BATCH, date);
        AtomicInteger loads = new AtomicInteger();

        var london = cache.getOrLoad(key, 13, now, () -> {
            loads.incrementAndGet();
            return regionalBatch(date, now);
        });
        var northScotland = cache.getOrLoad(key, 1, now, () -> {
            loads.incrementAndGet();
            return regionalBatch(date, now);
        });

        assertThat(loads).hasValue(1);
        assertThat(london.regionId()).isEqualTo(13);
        assertThat(northScotland.regionId()).isEqualTo(1);
        assertThat(cache.estimatedSize()).isEqualTo(1);
    }

    @Test
    void regionalBatchProjectionReturnsAllFourteenSnapshotsFromTheSharedLoad() {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        EnergyForecastCache cache = cache(clock, new EnergyForecastCacheProperties());
        LocalDate date = LocalDate.parse("2025-01-01");
        AtomicInteger loads = new AtomicInteger();

        var batch = cache.getOrLoadRegionalBatch(date, now, () -> {
            loads.incrementAndGet();
            return regionalBatch(date, now);
        });

        assertThat(batch).hasSize(14).containsKeys(IntStream.rangeClosed(1, 14).boxed().toArray(Integer[]::new));
        assertThat(batch.values()).allSatisfy(snapshot -> assertThat(snapshot.freshness())
                .isEqualTo(ForecastFreshness.FRESH));
        assertThat(loads).hasValue(1);
    }

    @Test
    void maximumSizeBoundsEntriesAndDifferentKeysLoadIndependently() {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        EnergyForecastCacheProperties properties = new EnergyForecastCacheProperties();
        properties.setMaximumEntries(1);
        EnergyForecastCache cache = cache(clock, properties);
        LocalDate first = LocalDate.parse("2025-01-01");
        LocalDate second = first.plusDays(1);
        AtomicInteger loads = new AtomicInteger();
        cache.getOrLoad(nationalKey(first), null, now, () -> {
            loads.incrementAndGet(); return nationalData(first, now, List.of(slot(now)));
        });
        cache.getOrLoad(nationalKey(second), null, now, () -> {
            loads.incrementAndGet(); return nationalData(second, now, List.of(slotAtNoon(second)));
        });
        cache.estimatedSize();
        cache.getOrLoad(nationalKey(first), null, now, () -> {
            loads.incrementAndGet(); return nationalData(first, now, List.of(slot(now)));
        });
        assertThat(loads).hasValue(3);
        assertThat(cache.estimatedSize()).isLessThanOrEqualTo(1);
    }

    @Test
    void boundsConcurrentProviderLoadsAcrossIndependentKeys() throws Exception {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        EnergyForecastCacheProperties properties = new EnergyForecastCacheProperties();
        properties.setMaximumConcurrentLoads(2);
        properties.setMaximumInFlightKeys(8);
        CountDownLatch twoStarted = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximumActive = new AtomicInteger();
        CountDownLatch flightsCleaned = new CountDownLatch(5);
        EnergyForecastCache cache = cache(clock, properties, EnergyMetrics.noop(), (key, point) -> {
            if (point == EnergyForecastCache.InterleavingPoint.AFTER_FLIGHT_CLEANUP) flightsCleaned.countDown();
        });
        ExecutorService callers = Executors.newFixedThreadPool(5);
        try {
            List<Future<EnergyForecastSnapshot>> results = IntStream.range(0, 5).mapToObj(index -> {
                LocalDate date = LocalDate.parse("2025-01-01").plusDays(index);
                return callers.submit(() -> cache.getOrLoad(nationalKey(date), null, now, () -> {
                    int current = active.incrementAndGet();
                    maximumActive.accumulateAndGet(current, Math::max);
                    twoStarted.countDown();
                    await(release);
                    active.decrementAndGet();
                    return nationalData(date, now, List.of(slotAtNoon(date)));
                }));
            }).toList();
            assertThat(twoStarted.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(maximumActive.get()).isEqualTo(2);
            release.countDown();
            for (Future<EnergyForecastSnapshot> result : results) result.get(3, TimeUnit.SECONDS);
            assertThat(flightsCleaned.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(maximumActive.get()).isEqualTo(2);
            assertThat(cache.inFlightCount()).isZero();
        } finally {
            release.countDown();
            callers.shutdownNow();
        }
    }

    @Test
    void callerInterruptionDoesNotCancelARefreshNeededByAnotherCaller() throws Exception {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        MutableClock clock = new MutableClock(now);
        EnergyForecastCacheProperties properties = new EnergyForecastCacheProperties();
        LocalDate date = LocalDate.parse("2025-01-01");
        var key = nationalKey(date);
        CountDownLatch loaderStarted = new CountDownLatch(1);
        CountDownLatch releaseLoader = new CountDownLatch(1);
        CountDownLatch interruptedCallerReturned = new CountDownLatch(1);
        CountDownLatch secondCallerJoined = new CountDownLatch(1);
        AtomicInteger loads = new AtomicInteger();
        AtomicReference<Thread> interruptedThread = new AtomicReference<>();
        AtomicReference<DependencyUnavailableException> interruption = new AtomicReference<>();
        EnergyForecastCache cache = cache(clock, properties, EnergyMetrics.noop(), (observedKey, point) -> {
            if (key.equals(observedKey) && point == EnergyForecastCache.InterleavingPoint.AFTER_SINGLE_FLIGHT_JOIN) {
                secondCallerJoined.countDown();
            }
        });
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            callers.submit(() -> {
                interruptedThread.set(Thread.currentThread());
                try {
                    cache.getOrLoad(key, null, now, () -> {
                        loads.incrementAndGet();
                        loaderStarted.countDown();
                        await(releaseLoader);
                        return nationalData(date, now, List.of(slot(now)));
                    });
                } catch (DependencyUnavailableException exception) {
                    interruption.set(exception);
                } finally {
                    interruptedCallerReturned.countDown();
                }
            });
            assertThat(loaderStarted.await(3, TimeUnit.SECONDS)).isTrue();
            interruptedThread.get().interrupt();
            assertThat(interruptedCallerReturned.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(interruption.get()).hasMessageContaining("interrupted");
            assertThat(cache.inFlightCount()).isEqualTo(1);
            assertThat(cache.availableInFlightPermits()).isEqualTo(properties.getMaximumInFlightKeys() - 1);

            Future<EnergyForecastSnapshot> secondCaller = callers.submit(() -> cache.getOrLoad(key, null, now,
                    () -> {
                        loads.incrementAndGet();
                        return nationalData(date, now, List.of(slot(now)));
                    }));
            assertThat(secondCallerJoined.await(3, TimeUnit.SECONDS)).isTrue();
            releaseLoader.countDown();
            assertThat(secondCaller.get(3, TimeUnit.SECONDS).generationCoverage().validSlots()).isEqualTo(1);
            assertThat(loads).hasValue(1);
            assertThat(cache.inFlightCount()).isZero();
            assertThat(cache.availableInFlightPermits()).isEqualTo(properties.getMaximumInFlightKeys());
        } finally {
            releaseLoader.countDown();
            callers.shutdownNow();
        }
    }

    private EnergyForecastCache cache(MutableClock clock, EnergyForecastCacheProperties properties) {
        return cache(clock, properties, EnergyMetrics.noop());
    }

    private EnergyForecastCache cache(MutableClock clock, EnergyForecastCacheProperties properties,
                                      EnergyMetrics metrics) {
        EnergyForecastCache cache = new EnergyForecastCache(properties, clock, metrics);
        caches.add(cache);
        return cache;
    }

    private EnergyForecastCache cache(MutableClock clock, EnergyForecastCacheProperties properties,
                                      EnergyMetrics metrics,
                                      BiConsumer<EnergyForecastCache.LoadKey, EnergyForecastCache.InterleavingPoint> hook) {
        EnergyForecastCache cache = new EnergyForecastCache(properties, clock, metrics) {
            @Override
            void onInterleavingPoint(LoadKey key, InterleavingPoint point) {
                hook.accept(key, point);
            }
        };
        caches.add(cache);
        return cache;
    }

    private static EnergyForecastCache.LoadKey nationalKey(LocalDate date) {
        return new EnergyForecastCache.LoadKey(EnergyForecastCache.LoadScope.NATIONAL, date);
    }

    private static EnergyForecastCache.LoadedData nationalData(LocalDate date, Instant fetchedAt,
                                                               List<GenerationSlot> generation) {
        EnergyForecastSnapshot snapshot = snapshot(null, date, fetchedAt, generation, List.of());
        return EnergyForecastCache.LoadedData.national(snapshot, fetchedAt);
    }

    private static EnergyForecastCache.LoadedData regionalBatch(LocalDate date, Instant fetchedAt) {
        Map<Integer, EnergyForecastSnapshot> snapshots = new LinkedHashMap<>();
        for (CiRegion region : CiRegion.dnoRegions()) {
            snapshots.put(region.getId(), snapshot(region.getId(), date, fetchedAt,
                    List.of(slot(date.atStartOfDay(ZoneId.of("Europe/London")).toInstant())), List.of()));
        }
        return EnergyForecastCache.LoadedData.regionalBatch(snapshots, fetchedAt);
    }

    private static EnergyForecastCache.LoadedData regionalBatchWithDataOnlyFor(
            LocalDate date, Instant fetchedAt, int regionWithData) {
        Map<Integer, EnergyForecastSnapshot> snapshots = new LinkedHashMap<>();
        for (CiRegion region : CiRegion.dnoRegions()) {
            List<GenerationSlot> generation = region.getId() == regionWithData
                    ? slots(date) : List.of();
            snapshots.put(region.getId(), snapshot(region.getId(), date, fetchedAt, generation, List.of()));
        }
        return EnergyForecastCache.LoadedData.regionalBatch(snapshots, fetchedAt);
    }

    private static EnergyForecastSnapshot snapshot(Integer regionId, LocalDate date, Instant fetchedAt,
                                                   List<GenerationSlot> generation,
                                                   List<CarbonIntensitySlot> intensity) {
        ZoneId london = ZoneId.of("Europe/London");
        Instant from = date.atStartOfDay(london).toInstant();
        Instant to = date.plusDays(3).atStartOfDay(london).toInstant();
        return EnergyForecastSnapshotFactory.create(regionId, EnergyDataSource.CARBON_INTENSITY_API,
                from, to, fetchedAt, fetchedAt, generation, fetchedAt, intensity);
    }

    private static List<GenerationSlot> slots(LocalDate date) {
        Instant start = date.atStartOfDay(ZoneId.of("Europe/London")).toInstant();
        List<GenerationSlot> values = new ArrayList<>();
        for (int index = 0; index < 144; index++) values.add(slot(start.plusSeconds(1800L * index)));
        return values;
    }

    private static GenerationSlot slot(Instant from) {
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        for (FuelType fuel : FuelType.values()) mix.put(fuel, fuel == FuelType.GAS ? 100.0 : 0.0);
        OffsetDateTime start = from.atOffset(ZoneOffset.UTC);
        return new GenerationSlot(start, start.plusMinutes(30), mix);
    }

    private static GenerationSlot slotAtNoon(LocalDate date) {
        return slot(date.atStartOfDay(ZoneOffset.UTC).toInstant().plus(Duration.ofHours(12)));
    }

    private static void await(CountDownLatch latch) {
        await(latch, 3);
    }

    private static void await(CountDownLatch latch, long timeoutSeconds) {
        try {
            if (!latch.await(timeoutSeconds, TimeUnit.SECONDS)) throw new AssertionError("Timed out waiting on test latch");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Test loader was interrupted", exception);
        }
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;
        private final ZoneId zone;

        private MutableClock(Instant initial) { this(initial, ZoneOffset.UTC); }
        private MutableClock(Instant initial, ZoneId zone) {
            this.current = new AtomicReference<>(initial);
            this.zone = zone;
        }
        private void set(Instant instant) { current.set(instant); }
        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId value) { return new MutableClock(current.get(), value); }
        @Override public Instant instant() { return current.get(); }
    }
}
