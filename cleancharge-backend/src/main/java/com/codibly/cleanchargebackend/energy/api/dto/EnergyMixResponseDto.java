package com.codibly.cleanchargebackend.energy.api.dto;

import java.util.List;

public record EnergyMixResponseDto(
        List<EnergyMixDayDto> days
) {}
