package com.codibly.cleanchargebackend.reservation.domain;

import java.time.Instant;
import java.util.regex.Pattern;

public final class ReservationRules {

    // Restrict to the portable year range supported by Java/JDBC/PostgreSQL TIMESTAMPTZ.
    private static final Instant MIN_DATABASE_INSTANT = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_DATABASE_INSTANT = Instant.parse("9999-12-31T23:59:59.999999Z");
    private static final Pattern CHARGER_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,79}");

    private ReservationRules() {
    }

    public static void validate(String chargerId, Instant startAt, int durationHours) {
        requireChargerId(chargerId);
        requireDuration(durationHours);
        requireDatabasePrecision(startAt);
        requireDatabaseRange(startAt);
    }

    public static void requireChargerId(String chargerId) {
        if (chargerId == null || !CHARGER_ID.matcher(chargerId).matches()) {
            throw new InvalidReservationRequestException();
        }
    }

    public static void requireDuration(int durationHours) {
        if (durationHours < 1 || durationHours > 6) {
            throw new InvalidReservationRequestException();
        }
    }

    public static void requireDatabasePrecision(Instant instant) {
        if (instant == null || instant.getNano() % 1_000 != 0) {
            throw new InvalidReservationRequestException();
        }
    }

    public static void requireDatabaseRange(Instant instant) {
        if (instant == null || instant.isBefore(MIN_DATABASE_INSTANT) || instant.isAfter(MAX_DATABASE_INSTANT)) {
            throw new InvalidReservationRequestException();
        }
    }
}
