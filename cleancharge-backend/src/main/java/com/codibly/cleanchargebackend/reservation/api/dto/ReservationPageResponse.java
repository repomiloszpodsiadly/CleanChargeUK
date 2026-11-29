package com.codibly.cleanchargebackend.reservation.api.dto;

import java.util.List;

public record ReservationPageResponse(
        List<ReservationDto> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public ReservationPageResponse {
        items = List.copyOf(items);
    }
}
