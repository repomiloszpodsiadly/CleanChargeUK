package com.codibly.cleanchargebackend.reservation.application;

public class ReservationUnavailableException extends RuntimeException {

    public ReservationUnavailableException(Throwable cause) {
        super("Booking persistence is temporarily unavailable", cause);
    }
}
