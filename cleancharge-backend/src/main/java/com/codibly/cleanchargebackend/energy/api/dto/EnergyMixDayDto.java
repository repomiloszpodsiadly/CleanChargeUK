package com.codibly.cleanchargebackend.energy.api.dto;

import com.codibly.cleanchargebackend.shared.api.dto.FuelShareDto;
import java.time.LocalDate;
import java.util.List;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus;

public record EnergyMixDayDto(
        LocalDate date,
        int expectedSlots,
        int validSlots,
        double coveragePercentage,
        EnergyDataStatus status,
        List<FuelShareDto> mix,
        Double cleanEnergyPercentage
) {}
