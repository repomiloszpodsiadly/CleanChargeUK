package com.codibly.cleanchargebackend.charging.application;

public class InvalidChargerQueryException extends RuntimeException {

    public InvalidChargerQueryException() {
        super("The charger query is invalid");
    }
}
