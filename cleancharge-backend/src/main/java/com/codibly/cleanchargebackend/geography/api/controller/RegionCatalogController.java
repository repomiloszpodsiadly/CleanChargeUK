package com.codibly.cleanchargebackend.geography.api.controller;

import com.codibly.cleanchargebackend.geography.api.dto.CiRegionDto;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/energy/regions")
public class RegionCatalogController {

    @GetMapping
    public List<CiRegionDto> getDnoRegions() {
        return CiRegion.dnoRegions().stream()
                .map(region -> new CiRegionDto(region.getId(), region.getShortName()))
                .toList();
    }
}
