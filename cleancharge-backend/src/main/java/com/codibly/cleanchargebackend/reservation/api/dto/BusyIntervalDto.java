package com.codibly.cleanchargebackend.reservation.api.dto;

import java.time.Instant;

public record BusyIntervalDto(Instant startAt, Instant endAt) {
}
