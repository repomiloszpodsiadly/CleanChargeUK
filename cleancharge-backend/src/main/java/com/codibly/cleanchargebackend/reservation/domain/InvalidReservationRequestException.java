package com.codibly.cleanchargebackend.reservation.domain;

public class InvalidReservationRequestException extends RuntimeException {

    public InvalidReservationRequestException() {
        super("The reservation request is invalid");
    }

    public InvalidReservationRequestException(Throwable cause) {
        super("The reservation request is invalid", cause);
    }
}
