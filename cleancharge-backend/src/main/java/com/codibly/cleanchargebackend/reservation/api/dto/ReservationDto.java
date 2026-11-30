package com.codibly.cleanchargebackend.reservation.api.dto;

import java.time.Instant;
import java.util.UUID;

public record ReservationDto(
        UUID id,
        String chargerId,
        String chargerName,
        Instant startAt,
        Instant endAt,
        int durationHours,
        Instant createdAt
) {
}
