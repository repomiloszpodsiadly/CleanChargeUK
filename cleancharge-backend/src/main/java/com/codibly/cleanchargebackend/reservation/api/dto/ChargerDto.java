package com.codibly.cleanchargebackend.reservation.api.dto;

import java.math.BigDecimal;

public record ChargerDto(
        String id,
        String name,
        String locality,
        short regionId,
        BigDecimal latitude,
        BigDecimal longitude,
        BigDecimal powerKw,
        String connector,
        String chargingType,
        String source,
        boolean active
) {
}
