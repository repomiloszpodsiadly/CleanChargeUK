package com.codibly.cleanchargebackend.reservation.application;

public class ReservationConflictException extends RuntimeException {

    public ReservationConflictException(Throwable cause) {
        super("The charger is no longer available for the requested interval", cause);
    }
}
