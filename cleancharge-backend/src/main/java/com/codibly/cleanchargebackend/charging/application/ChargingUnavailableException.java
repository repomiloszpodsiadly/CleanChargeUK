package com.codibly.cleanchargebackend.charging.application;

public class ChargingUnavailableException extends RuntimeException {

    public ChargingUnavailableException(Throwable cause) {
        super("Charging catalogue is temporarily unavailable", cause);
    }
}
