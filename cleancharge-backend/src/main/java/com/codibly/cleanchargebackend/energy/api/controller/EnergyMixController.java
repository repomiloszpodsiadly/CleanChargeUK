package com.codibly.cleanchargebackend.energy.api.controller;

import com.codibly.cleanchargebackend.energy.api.dto.EnergyMixResponseDto;
import com.codibly.cleanchargebackend.energy.api.mapper.EnergyMixApiMapper;
import com.codibly.cleanchargebackend.energy.application.EnergyMixService;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/energy/daily")
@RequiredArgsConstructor
public class EnergyMixController {

    private final EnergyMixService energyMixService;

    @GetMapping
    public EnergyMixResponseDto getEnergyMix(
            @org.springframework.web.bind.annotation.RequestParam(required = false) Integer regionId
    ) {
        return EnergyMixApiMapper.toResponse(energyMixService.getDailyMix(regionId));
    }
}
