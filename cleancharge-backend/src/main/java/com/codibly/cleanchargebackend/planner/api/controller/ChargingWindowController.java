package com.codibly.cleanchargebackend.planner.api.controller;

import com.codibly.cleanchargebackend.planner.api.dto.OptimalChargingWindowResponseDto;
import com.codibly.cleanchargebackend.planner.api.mapper.ChargingWindowApiMapper;
import com.codibly.cleanchargebackend.planner.application.OptimalChargingWindowService;
import org.springframework.web.bind.annotation.RequestParam;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/planner/optimal-window")
@RequiredArgsConstructor
public class ChargingWindowController {

    private final OptimalChargingWindowService service;

    @GetMapping
    public OptimalChargingWindowResponseDto getOptimalWindow(
            @RequestParam int hours,
            @RequestParam(required = false) Integer regionId
    ) {
        return ChargingWindowApiMapper.toResponse(service.findOptimalWindow(hours, regionId));
    }
}
