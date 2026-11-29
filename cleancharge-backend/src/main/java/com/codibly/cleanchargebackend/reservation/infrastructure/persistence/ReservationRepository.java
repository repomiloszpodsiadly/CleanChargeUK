package com.codibly.cleanchargebackend.reservation.infrastructure.persistence;

import com.codibly.cleanchargebackend.reservation.domain.ReservationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReservationRepository extends JpaRepository<ReservationEntity, UUID> {

    long countByOwnerIdAndStatusAndEndAtAfter(UUID ownerId, ReservationStatus status, Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select reservation from ReservationEntity reservation "
            + "where reservation.id = :id and reservation.ownerId = :ownerId")
    Optional<ReservationEntity> findByIdAndOwnerIdForUpdate(
            @Param("id") UUID id,
            @Param("ownerId") UUID ownerId
    );

    Page<ReservationEntity> findByOwnerId(UUID ownerId, Pageable pageable);

    @Query("select reservation from ReservationEntity reservation "
            + "where reservation.ownerId = :ownerId "
            + "and reservation.endAt > :from and reservation.startAt < :to "
            + "and reservation.status = :status")
    Page<ReservationEntity> findOwnerReservations(
            @Param("ownerId") UUID ownerId,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("status") ReservationStatus status,
            Pageable pageable
    );

    @Query("select reservation from ReservationEntity reservation "
            + "where reservation.chargerId = :chargerId "
            + "and reservation.status = :status "
            + "and reservation.endAt > :from and reservation.startAt < :to "
            + "order by reservation.startAt, reservation.id")
    List<ReservationEntity> findOverlappingReservations(
            @Param("chargerId") String chargerId,
            @Param("status") ReservationStatus status,
            @Param("from") Instant from,
            @Param("to") Instant to
    );
}
