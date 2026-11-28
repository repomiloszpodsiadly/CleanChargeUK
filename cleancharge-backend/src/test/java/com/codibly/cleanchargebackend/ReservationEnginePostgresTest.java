package com.codibly.cleanchargebackend;

import com.codibly.cleanchargebackend.identity.application.DemoUserPrincipal;
import com.codibly.cleanchargebackend.identity.infrastructure.persistence.DemoUserEntity;
import com.codibly.cleanchargebackend.identity.infrastructure.persistence.DemoUserRepository;
import com.codibly.cleanchargebackend.reservation.domain.InvalidReservationRequestException;
import com.codibly.cleanchargebackend.reservation.domain.ReservationStatus;
import com.codibly.cleanchargebackend.reservation.application.CreateReservationCommand;
import com.codibly.cleanchargebackend.reservation.application.ReservationConflictException;
import com.codibly.cleanchargebackend.reservation.application.ReservationLimitExceededException;
import com.codibly.cleanchargebackend.reservation.application.ReservationNotFoundException;
import com.codibly.cleanchargebackend.reservation.application.ReservationService;
import com.codibly.cleanchargebackend.reservation.infrastructure.persistence.ReservationEntity;
import com.codibly.cleanchargebackend.reservation.infrastructure.persistence.ReservationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Import({TestcontainersConfiguration.class, ReservationEnginePostgresTest.ReservationClockConfiguration.class})
@SpringBootTest
class ReservationEnginePostgresTest {

    private static final Instant NOW = Instant.parse("2026-03-29T00:30:00Z");

    @Autowired private ReservationService reservationService;
    @Autowired private ReservationRepository reservationRepository;
    @Autowired private DemoUserRepository demoUserRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TestClock clock;

    @BeforeEach
    void cleanReservationDataAndResetClock() {
        jdbc.update("DELETE FROM cleancharge.reservations");
        jdbc.update("DELETE FROM cleancharge.demo_users");
        jdbc.update("DELETE FROM cleancharge.chargers WHERE id = 'inactive-test-charger'");
        clock.set(NOW);
    }

    @Test
    void createsAtArbitraryOffsetTimeAndUsesElapsedDurationAcrossSpringDstTransition() {
        DemoUserPrincipal owner = newOwner();
        Instant offsetStart = Instant.parse("2026-06-01T14:15:00Z");
        ReservationEntity reservation = reservationService.create(owner,
                new CreateReservationCommand("demo-aberdeen-01", offsetStart, 1));

        assertEquals(offsetStart, reservation.getStartAt());
        assertEquals(offsetStart.plusSeconds(3600), reservation.getEndAt());
        assertEquals(ReservationStatus.CONFIRMED, reservation.getStatus());
        assertNotNull(reservation.getId());
        assertEquals(NOW, reservation.getCreatedAt());

        ReservationEntity springDst = reservationService.create(owner,
                new CreateReservationCommand("demo-edinburgh-01", NOW, 2));
        assertEquals(7200, springDst.getEndAt().getEpochSecond() - springDst.getStartAt().getEpochSecond());

        Instant autumnClock = Instant.parse("2026-10-25T00:30:00Z");
        clock.set(autumnClock);
        ReservationEntity autumnDst = reservationService.create(owner,
                new CreateReservationCommand("demo-liverpool-01", autumnClock, 2));
        assertEquals(7200, autumnDst.getEndAt().getEpochSecond() - autumnDst.getStartAt().getEpochSecond());
    }

    @Test
    void acceptsOneAndSixHoursAndRejectsInvalidDurationPrecisionAndDatabaseRange() {
        DemoUserPrincipal owner = newOwner();
        ReservationEntity oneHour = reservationService.create(owner,
                new CreateReservationCommand("demo-aberdeen-01", NOW, 1));
        ReservationEntity sixHours = reservationService.create(owner,
                new CreateReservationCommand("demo-birmingham-01", NOW, 6));
        assertEquals(3600, oneHour.getEndAt().getEpochSecond() - oneHour.getStartAt().getEpochSecond());
        assertEquals(21600, sixHours.getEndAt().getEpochSecond() - sixHours.getStartAt().getEpochSecond());

        assertThrows(InvalidReservationRequestException.class, () -> reservationService.create(owner,
                new CreateReservationCommand("demo-cardiff-01", NOW, 0)));
        assertThrows(InvalidReservationRequestException.class, () -> reservationService.create(owner,
                new CreateReservationCommand("demo-cardiff-01", NOW, 7)));
        assertThrows(InvalidReservationRequestException.class, () -> reservationService.create(owner,
                new CreateReservationCommand("demo-cardiff-01", NOW.plusNanos(1), 1)));
        assertThrows(InvalidReservationRequestException.class, () -> reservationService.create(owner,
                new CreateReservationCommand("demo-cardiff-01", Instant.parse("+10000-01-01T00:00:00Z"), 1)));
        assertThrows(InvalidReservationRequestException.class, () -> reservationService.create(owner,
                new CreateReservationCommand("x".repeat(81), NOW, 1)));
    }

    @Test
    void rejectsPastStartButAllowsExactNowAndOffsetInstants() {
        DemoUserPrincipal owner = newOwner();
        assertThrows(InvalidReservationRequestException.class, () -> reservationService.create(owner,
                new CreateReservationCommand("demo-aberdeen-01", NOW.minusNanos(1_000), 1)));
        assertEquals(NOW, reservationService.create(owner,
                new CreateReservationCommand("demo-aberdeen-01", NOW, 1)).getStartAt());
    }

    @Test
    void exclusionConstraintRejectsOverlapButAllowsAdjacencyAndAnotherCharger() {
        DemoUserPrincipal owner = newOwner();
        reservationService.create(owner, new CreateReservationCommand("demo-aberdeen-01", NOW, 2));
        reservationService.create(owner, new CreateReservationCommand("demo-aberdeen-01", NOW.plusSeconds(7200), 1));
        reservationService.create(owner, new CreateReservationCommand("demo-edinburgh-01", NOW, 2));

        assertThrows(ReservationConflictException.class, () -> reservationService.create(newOwner(),
                new CreateReservationCommand("demo-aberdeen-01", NOW, 2)));
        ReservationConflictException conflict = assertThrows(ReservationConflictException.class,
                () -> reservationService.create(newOwner(),
                        new CreateReservationCommand("demo-aberdeen-01", NOW.plusSeconds(3600), 1)));
        assertEquals("The charger is no longer available for the requested interval", conflict.getMessage());
        assertThrows(ReservationConflictException.class, () -> reservationService.create(newOwner(),
                new CreateReservationCommand("demo-aberdeen-01", NOW, 4)));
        assertEquals(3, reservationRepository.count());
    }

    @Test
    void unknownAndInactiveChargersAreBothNotFound() {
        DemoUserPrincipal owner = newOwner();
        jdbc.update("""
                INSERT INTO cleancharge.chargers
                    (id, name, locality, latitude, longitude, region_id, power_kw, connector, active)
                VALUES ('inactive-test-charger', 'Inactive test', 'Aberdeen', 57.1497, -2.0943, 1, 50, 'CCS2', FALSE)
                """);

        assertThrows(ReservationNotFoundException.class, () -> reservationService.create(owner,
                new CreateReservationCommand("does-not-exist", NOW, 1)));
        assertThrows(ReservationNotFoundException.class, () -> reservationService.create(owner,
                new CreateReservationCommand("inactive-test-charger", NOW, 1)));
    }

    @Test
    void enforcesTenActiveReservationsAtomicallyAndCancelledRowsReleaseTheLimit() {
        DemoUserPrincipal owner = newOwner();
        List<ReservationEntity> created = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            created.add(reservationService.create(owner, new CreateReservationCommand(
                    "demo-aberdeen-01", NOW.plusSeconds(index * 3600L), 1)));
        }
        assertThrows(ReservationLimitExceededException.class, () -> reservationService.create(owner,
                new CreateReservationCommand("demo-birmingham-01", NOW.plusSeconds(40_000), 1)));

        reservationService.cancel(owner, created.getFirst().getId());
        ReservationEntity next = reservationService.create(owner,
                new CreateReservationCommand("demo-birmingham-01", NOW.plusSeconds(40_000), 1));
        assertEquals(ReservationStatus.CONFIRMED, next.getStatus());
    }

    @Test
    void cancellationIsIdempotentOwnerScopedAndAllowsElapsedBookings() {
        DemoUserPrincipal owner = newOwner();
        DemoUserPrincipal other = newOwner();
        ReservationEntity reservation = reservationService.create(owner,
                new CreateReservationCommand("demo-aberdeen-01", NOW, 1));

        assertThrows(ReservationNotFoundException.class,
                () -> reservationService.cancel(other, reservation.getId()));
        assertThrows(ReservationNotFoundException.class,
                () -> reservationService.cancel(owner, UUID.randomUUID()));

        clock.set(NOW.plusSeconds(7200));
        ReservationEntity cancelled = reservationService.cancel(owner, reservation.getId());
        ReservationEntity repeated = reservationService.cancel(owner, reservation.getId());
        assertEquals(ReservationStatus.CANCELLED, cancelled.getStatus());
        assertEquals(NOW.plusSeconds(7200), cancelled.getCancelledAt());
        assertEquals(cancelled.getCancelledAt(), repeated.getCancelledAt());
        assertEquals(1, reservationRepository.count());
    }

    @Test
    void committedCancellationAllowsImmediateRebookingOfTheInterval() {
        DemoUserPrincipal owner = newOwner();
        ReservationEntity original = reservationService.create(owner,
                new CreateReservationCommand("demo-aberdeen-01", NOW, 1));
        reservationService.cancel(owner, original.getId());

        ReservationEntity replacement = reservationService.create(newOwner(),
                new CreateReservationCommand("demo-aberdeen-01", NOW, 1));
        assertNotEquals(original.getId(), replacement.getId());
        assertEquals(2, reservationRepository.count());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.reservations
                WHERE charger_id = 'demo-aberdeen-01' AND status = 'CONFIRMED'
                """, Integer.class));
    }

    @Test
    void concurrentDifferentOwnersProduceOneCommitAndOneNamedConflict() throws Exception {
        DemoUserPrincipal ownerA = newOwner();
        DemoUserPrincipal ownerB = newOwner();
        List<Object> outcomes = race(
                () -> reservationService.create(ownerA,
                        new CreateReservationCommand("demo-aberdeen-01", NOW.plusSeconds(3600), 2)),
                () -> reservationService.create(ownerB,
                        new CreateReservationCommand("demo-aberdeen-01", NOW.plusSeconds(3600), 2)));

        assertEquals(1, outcomes.stream().filter(ReservationEntity.class::isInstance).count());
        assertEquals(1, outcomes.stream().filter(ReservationConflictException.class::isInstance).count());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.reservations WHERE charger_id = 'demo-aberdeen-01'
                """, Integer.class));
    }

    @Test
    void concurrentDifferentChargersBothCommit() throws Exception {
        List<Object> outcomes = race(
                () -> reservationService.create(newOwner(),
                        new CreateReservationCommand("demo-aberdeen-01", NOW.plusSeconds(3600), 2)),
                () -> reservationService.create(newOwner(),
                        new CreateReservationCommand("demo-edinburgh-01", NOW.plusSeconds(3600), 2)));

        assertEquals(2, outcomes.stream().filter(ReservationEntity.class::isInstance).count());
        assertEquals(2, reservationRepository.count());
    }

    @Test
    void concurrentOwnerLimitAttemptsSerializeOnTheStableOwnerRow() throws Exception {
        DemoUserPrincipal owner = newOwner();
        for (int index = 0; index < 9; index++) {
            reservationService.create(owner, new CreateReservationCommand(
                    "demo-aberdeen-01", NOW.plusSeconds(index * 3600L), 1));
        }

        List<Object> outcomes = race(
                () -> reservationService.create(owner,
                        new CreateReservationCommand("demo-birmingham-01", NOW.plusSeconds(50_000), 1)),
                () -> reservationService.create(owner,
                        new CreateReservationCommand("demo-edinburgh-01", NOW.plusSeconds(50_000), 1)));

        assertEquals(1, outcomes.stream().filter(ReservationEntity.class::isInstance).count());
        assertEquals(1, outcomes.stream().filter(ReservationLimitExceededException.class::isInstance).count());
        assertEquals(10, reservationRepository.count());
    }

    private List<Object> race(Callable<ReservationEntity> first, Callable<ReservationEntity> second) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Object> a = executor.submit(() -> invokeAfterBarrier(first, start));
            Future<Object> b = executor.submit(() -> invokeAfterBarrier(second, start));
            return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private static Object invokeAfterBarrier(Callable<ReservationEntity> operation, CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
            return operation.call();
        } catch (ReservationConflictException | ReservationLimitExceededException expected) {
            return expected;
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        }
    }

    private DemoUserPrincipal newOwner() {
        UUID id = UUID.randomUUID();
        Instant expiresAt = NOW.plusSeconds(86_400);
        demoUserRepository.saveAndFlush(new DemoUserEntity(id, UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", ""), NOW, expiresAt));
        return new DemoUserPrincipal(id, expiresAt);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ReservationClockConfiguration {
        @Bean
        @Primary
        TestClock reservationTestClock() {
            return new TestClock(NOW);
        }
    }

    static final class TestClock extends Clock {
        private final AtomicReference<Instant> now;

        private TestClock(Instant initial) {
            now = new AtomicReference<>(initial);
        }

        void set(Instant instant) {
            now.set(instant);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }
}
