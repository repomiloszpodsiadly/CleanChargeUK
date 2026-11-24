package com.codibly.cleanchargebackend.energy.api.controller;

import com.codibly.cleanchargebackend.energy.api.dto.RegionDashboardSummaryDto;
import com.codibly.cleanchargebackend.energy.api.mapper.RegionDashboardApiMapper;
import com.codibly.cleanchargebackend.energy.application.RegionDashboardService;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/api/v1/regions", "/api/regions"})
@RequiredArgsConstructor
public class RegionDashboardController {

    private final RegionDashboardService regionDashboardService;

    @GetMapping("/{regionId}/summary")
    public RegionDashboardSummaryDto getRegionSummary(@PathVariable int regionId) {
        return RegionDashboardApiMapper.toResponse(regionDashboardService.getRegionSummary(regionId));
    }
}
