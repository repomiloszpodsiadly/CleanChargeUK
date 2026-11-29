package com.codibly.cleanchargebackend.reservation.infrastructure.persistence;

import com.codibly.cleanchargebackend.reservation.domain.ReservationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "reservations", schema = "cleancharge")
public class ReservationEntity {

    @Id
    @Column(nullable = false)
    private UUID id;

    @Column(name = "charger_id", nullable = false, length = 80)
    private String chargerId;

    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(name = "end_at", nullable = false)
    private Instant endAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReservationStatus status;

    protected ReservationEntity() {
    }

    public ReservationEntity(UUID id, String chargerId, UUID ownerId, Instant startAt, Instant endAt,
                             Instant createdAt, Instant cancelledAt, ReservationStatus status) {
        this.id = id;
        this.chargerId = chargerId;
        this.ownerId = ownerId;
        this.startAt = startAt;
        this.endAt = endAt;
        this.createdAt = createdAt;
        this.cancelledAt = cancelledAt;
        this.status = status;
    }

    public void cancel(Instant cancellationTime) {
        if (status == ReservationStatus.CONFIRMED) {
            status = ReservationStatus.CANCELLED;
            cancelledAt = cancellationTime;
        }
    }

    public UUID getId() {
        return id;
    }

    public String getChargerId() {
        return chargerId;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public Instant getStartAt() {
        return startAt;
    }

    public Instant getEndAt() {
        return endAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public ReservationStatus getStatus() {
        return status;
    }
}
