package com.codibly.cleanchargebackend.planner.api.controller;

import com.codibly.cleanchargebackend.planner.api.dto.OptimalChargingWindowResponseDto;
import com.codibly.cleanchargebackend.planner.api.mapper.ChargingWindowApiMapper;
import com.codibly.cleanchargebackend.energy.domain.RegionScope;
import com.codibly.cleanchargebackend.planner.application.OptimalChargingWindowService;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/api/v1/optimal-charging-window", "/api/optimal-charging-window"})
@RequiredArgsConstructor
public class ChargingWindowController {

    private final OptimalChargingWindowService service;

    @GetMapping
    public OptimalChargingWindowResponseDto getOptimalWindow(
            @RequestParam int hours,
            @RequestParam(defaultValue = "NATIONAL") RegionScope region
    ) {
        var window = service.findOptimalWindow(hours, region);
        return ChargingWindowApiMapper.toResponse(window);
    }
}
