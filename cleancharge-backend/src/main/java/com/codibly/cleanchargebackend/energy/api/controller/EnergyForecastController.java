package com.codibly.cleanchargebackend.energy.api.controller;

import com.codibly.cleanchargebackend.energy.api.dto.EnergyForecastResponseDto;
import com.codibly.cleanchargebackend.energy.api.dto.RegionalEnergyForecastBatchDto;
import com.codibly.cleanchargebackend.energy.api.mapper.EnergyForecastApiMapper;
import com.codibly.cleanchargebackend.energy.application.EnergyForecastService;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshot;
import com.codibly.cleanchargebackend.shared.exception.InvalidRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/energy")
@RequiredArgsConstructor
public class EnergyForecastController {

    private final EnergyForecastService forecasts;
    private final Clock clock;

    @GetMapping("/forecast")
    public EnergyForecastResponseDto getForecast(@RequestParam MultiValueMap<String, String> parameters) {
        Integer regionId = optionalRegion(parameters);
        Instant asOf = clock.instant();
        EnergyForecastSnapshot snapshot = forecasts.loadThreeLondonDays(regionId, asOf);
        return EnergyForecastApiMapper.toTimeline(snapshot);
    }

    @GetMapping("/regions/forecast")
    public RegionalEnergyForecastBatchDto getRegionalForecast(
            @RequestParam MultiValueMap<String, String> parameters
    ) {
        if (!parameters.isEmpty()) throw new InvalidRequestException("This endpoint does not accept query parameters");
        Map<Integer, EnergyForecastSnapshot> snapshots = forecasts.loadRegionalForecastBatch(clock.instant());
        return EnergyForecastApiMapper.toRegionalBatch(snapshots);
    }

    private Integer optionalRegion(MultiValueMap<String, String> parameters) {
        if (!Set.of("regionId").containsAll(parameters.keySet())) {
            throw new InvalidRequestException("Only the regionId query parameter is supported");
        }
        if (!parameters.containsKey("regionId")) return null;
        var values = parameters.get("regionId");
        if (values == null || values.size() != 1 || values.getFirst() == null) {
            throw new InvalidRequestException("regionId must be provided once as a supported DNO region ID");
        }
        try {
            return Integer.valueOf(values.getFirst());
        } catch (NumberFormatException exception) {
            throw new InvalidRequestException("regionId must be an integer identifying a supported DNO region");
        }
    }
}
