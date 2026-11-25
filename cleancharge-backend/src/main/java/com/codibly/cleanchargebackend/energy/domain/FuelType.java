package com.codibly.cleanchargebackend.energy.domain;

import java.util.Locale;

public enum FuelType {
    GAS,
    COAL,
    BIOMASS,
    NUCLEAR,
    HYDRO,
    IMPORTS,
    OTHER,
    WIND,
    SOLAR;

    public static FuelType fromApi(String fuel) {
        if (fuel == null || fuel.isBlank()) {
            throw new IllegalArgumentException("Fuel name must not be blank");
        }
        try {
            return FuelType.valueOf(fuel.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return OTHER;
        }
    }

    public boolean isClean() {
        return switch (this) {
            case BIOMASS, NUCLEAR, HYDRO, WIND, SOLAR -> true;
            default -> false;
        };
    }
}
