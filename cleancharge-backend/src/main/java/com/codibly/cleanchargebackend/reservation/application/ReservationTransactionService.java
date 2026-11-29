package com.codibly.cleanchargebackend.reservation.application;

import com.codibly.cleanchargebackend.charging.infrastructure.persistence.ChargerEntity;
import com.codibly.cleanchargebackend.charging.infrastructure.persistence.ChargerRepository;
import com.codibly.cleanchargebackend.identity.application.DemoUserPrincipal;
import com.codibly.cleanchargebackend.identity.application.SessionRequiredException;
import com.codibly.cleanchargebackend.identity.infrastructure.persistence.DemoUserRepository;
import com.codibly.cleanchargebackend.reservation.domain.InvalidReservationRequestException;
import com.codibly.cleanchargebackend.reservation.domain.ReservationInterval;
import com.codibly.cleanchargebackend.reservation.domain.ReservationRules;
import com.codibly.cleanchargebackend.reservation.domain.ReservationStatus;
import com.codibly.cleanchargebackend.reservation.infrastructure.persistence.ReservationEntity;
import com.codibly.cleanchargebackend.reservation.infrastructure.persistence.ReservationRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
public class ReservationTransactionService {

    public static final int MAX_ACTIVE_RESERVATIONS_PER_OWNER = 10;

    private final DemoUserRepository demoUserRepository;
    private final ChargerRepository chargerRepository;
    private final ReservationRepository reservationRepository;
    private final Clock clock;

    public ReservationTransactionService(
            DemoUserRepository demoUserRepository,
            ChargerRepository chargerRepository,
            ReservationRepository reservationRepository,
            Clock clock
    ) {
        this.demoUserRepository = demoUserRepository;
        this.chargerRepository = chargerRepository;
        this.reservationRepository = reservationRepository;
        this.clock = clock;
    }

    @Transactional
    public ReservationEntity create(DemoUserPrincipal owner, CreateReservationCommand command) {
        lockOwner(owner.userId());
        Instant acceptedAt = clock.instant();
        if (command.startAt().isBefore(acceptedAt)) {
            throw new InvalidReservationRequestException();
        }
        ReservationInterval interval = ReservationInterval.of(command.startAt(), command.durationHours());

        ChargerEntity charger = chargerRepository.findByIdAndActiveTrue(command.chargerId())
                .orElseThrow(ReservationNotFoundException::new);
        Instant countAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        long activeReservations = reservationRepository.countByOwnerIdAndStatusAndEndAtAfter(
                owner.userId(), ReservationStatus.CONFIRMED, countAt);
        if (activeReservations >= MAX_ACTIVE_RESERVATIONS_PER_OWNER) {
            throw new ReservationLimitExceededException();
        }

        Instant insertedAt = clock.instant();
        if (command.startAt().isBefore(insertedAt)) {
            throw new InvalidReservationRequestException();
        }
        Instant createdAt = insertedAt.truncatedTo(ChronoUnit.MICROS);
        ReservationEntity reservation = new ReservationEntity(
                UUID.randomUUID(), charger.getId(), owner.userId(), interval.startAt(), interval.endAt(), createdAt,
                null, ReservationStatus.CONFIRMED);
        return reservationRepository.saveAndFlush(reservation);
    }

    @Transactional
    public ReservationEntity cancel(DemoUserPrincipal owner, UUID reservationId) {
        lockOwner(owner.userId());
        ReservationEntity reservation = reservationRepository.findByIdAndOwnerIdForUpdate(reservationId, owner.userId())
                .orElseThrow(ReservationNotFoundException::new);
        reservation.cancel(clock.instant().truncatedTo(ChronoUnit.MICROS));
        return reservation;
    }

    @Transactional
    public void delete(DemoUserPrincipal owner, UUID reservationId) {
        lockOwner(owner.userId());
        reservationRepository.findByIdAndOwnerIdForUpdate(reservationId, owner.userId())
                .ifPresent(reservationRepository::delete);
    }

    @Transactional(readOnly = true)
    public Page<ReservationEntity> findOwnerReservations(
            DemoUserPrincipal owner,
            Instant from,
            Instant to,
            ReservationStatus status,
            Pageable pageable
    ) {
        if (from == null) {
            return reservationRepository.findByOwnerId(owner.userId(), pageable);
        }
        return reservationRepository.findOwnerReservations(owner.userId(), from, to, status, pageable);
    }

    @Transactional(readOnly = true)
    public List<ReservationEntity> findAvailabilityReservations(String chargerId, Instant from, Instant to) {
        chargerRepository.findByIdAndActiveTrue(chargerId).orElseThrow(ReservationNotFoundException::new);
        return reservationRepository.findOverlappingReservations(
                chargerId, ReservationStatus.CONFIRMED, from, to);
    }

    private void lockOwner(UUID ownerId) {
        if (demoUserRepository.findByIdForUpdate(ownerId).isEmpty()) {
            throw new SessionRequiredException();
        }
    }
}
