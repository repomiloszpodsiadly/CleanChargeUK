package com.codibly.cleanchargebackend.reservation.api.dto;

import com.codibly.cleanchargebackend.reservation.domain.ReservationStatus;

import java.time.Instant;
import java.util.UUID;

public record ReservationDto(
        UUID id,
        String chargerId,
        String chargerName,
        Instant startAt,
        Instant endAt,
        int durationHours,
        ReservationStatus status,
        Instant createdAt,
        Instant cancelledAt
) {
}
