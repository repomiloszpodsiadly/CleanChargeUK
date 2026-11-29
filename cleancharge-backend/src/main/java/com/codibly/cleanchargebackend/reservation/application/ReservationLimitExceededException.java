package com.codibly.cleanchargebackend.reservation.application;

public class ReservationLimitExceededException extends RuntimeException {

    public ReservationLimitExceededException() {
        super("The active reservation limit has been reached");
    }
}
