package com.codibly.cleanchargebackend.reservation.application;

import java.time.Instant;

public record CreateReservationCommand(String chargerId, Instant startAt, int durationHours) {
}
