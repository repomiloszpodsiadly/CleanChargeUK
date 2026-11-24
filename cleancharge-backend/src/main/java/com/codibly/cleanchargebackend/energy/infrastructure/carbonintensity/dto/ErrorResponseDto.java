package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto;

public record ErrorResponseDto(
        ErrorDetail error
) {
    public record ErrorDetail(String code, String message) {}
}
