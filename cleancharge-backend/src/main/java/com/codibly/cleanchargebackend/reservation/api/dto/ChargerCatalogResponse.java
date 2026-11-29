package com.codibly.cleanchargebackend.reservation.api.dto;

import java.util.List;

public record ChargerCatalogResponse(List<ChargerDto> chargers) {
    public ChargerCatalogResponse {
        chargers = List.copyOf(chargers);
    }
}
