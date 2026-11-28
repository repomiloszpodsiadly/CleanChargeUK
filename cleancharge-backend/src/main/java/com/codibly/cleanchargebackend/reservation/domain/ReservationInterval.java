package com.codibly.cleanchargebackend.reservation.domain;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;

public record ReservationInterval(Instant startAt, Instant endAt) {

    public ReservationInterval {
        if (startAt == null || endAt == null || !endAt.isAfter(startAt)) {
            throw new InvalidReservationRequestException();
        }
        ReservationRules.requireDatabasePrecision(startAt);
        ReservationRules.requireDatabasePrecision(endAt);
        ReservationRules.requireDatabaseRange(startAt);
        ReservationRules.requireDatabaseRange(endAt);
    }

    public static ReservationInterval of(Instant startAt, int durationHours) {
        ReservationRules.requireDuration(durationHours);
        ReservationRules.requireDatabasePrecision(startAt);
        ReservationRules.requireDatabaseRange(startAt);
        try {
            return new ReservationInterval(startAt, startAt.plus(Duration.ofHours(durationHours)));
        } catch (DateTimeException | ArithmeticException exception) {
            throw new InvalidReservationRequestException(exception);
        }
    }
}
