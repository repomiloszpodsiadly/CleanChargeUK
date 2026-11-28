package com.codibly.cleanchargebackend.reservation.api.dto;

import java.time.Instant;
import java.util.List;

public record ChargerAvailabilityResponse(
        String chargerId,
        Instant from,
        Instant to,
        List<BusyIntervalDto> busy,
        Instant asOf
) {
    public ChargerAvailabilityResponse {
        busy = List.copyOf(busy);
    }
}
