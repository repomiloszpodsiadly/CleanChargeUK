package com.codibly.cleanchargebackend.charging.application;

public class ChargerNotFoundException extends RuntimeException {

    public ChargerNotFoundException() {
        super("Charger not found");
    }
}
