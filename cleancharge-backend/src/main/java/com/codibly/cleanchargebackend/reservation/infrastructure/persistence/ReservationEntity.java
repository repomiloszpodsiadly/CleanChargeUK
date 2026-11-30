package com.codibly.cleanchargebackend.reservation.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

    protected ReservationEntity() {
    }

    public ReservationEntity(UUID id, String chargerId, UUID ownerId, Instant startAt, Instant endAt,
                             Instant createdAt) {
        this.id = id;
        this.chargerId = chargerId;
        this.ownerId = ownerId;
        this.startAt = startAt;
        this.endAt = endAt;
        this.createdAt = createdAt;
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

}
