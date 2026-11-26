package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlotPolicy;
import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper.GenerationSlotMapper;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.*;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;

import org.springframework.stereotype.Repository;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

@Repository
public class CarbonIntensityEnergyDataAdapter implements EnergyDataPort {

    private static final Logger log = LoggerFactory.getLogger(CarbonIntensityEnergyDataAdapter.class);

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public CarbonIntensityEnergyDataAdapter(RestTemplate restTemplate, CarbonApiProperties properties) {
        this.restTemplate = restTemplate;
        this.baseUrl = properties.baseUrl().toString().replaceAll("/+$", "");
    }

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm'Z'")
                    .withZone(ZoneOffset.UTC);

    @Override
    public List<GenerationSlot> getNationalGeneration(Instant from, Instant to) {
        validateRange(from, to);
        String fromStr = FORMATTER.format(from);
        String toStr   = FORMATTER.format(to);

        String url = baseUrl + "/generation/{from}/{to}";
        GenerationApiResponse response = getForObject(url, GenerationApiResponse.class, fromStr, toStr);
        if (response == null || response.data() == null) {
            throw invalidResponse("Carbon Intensity returned an incomplete national generation response");
        }
        return mapIntervals(response.data(), from, to);
    }

    @Override
    public List<GenerationSlot> getCiRegionGeneration(int ciRegionId, Instant from, Instant to) {
        validateRange(from, to);
        CiRegion.fromId(ciRegionId);
        String fromStr = FORMATTER.format(from);
        String toStr   = FORMATTER.format(to);

        String url = baseUrl + "/regional/intensity/{from}/{to}/regionid/{regionid}";
        RegionIdApiResponse response = getForObject(url, RegionIdApiResponse.class, fromStr, toStr, ciRegionId);

        if (response == null || response.data() == null) {
            throw invalidResponse("Carbon Intensity returned an incomplete regional generation response");
        }

        if (response.data().stream().anyMatch(item -> item == null)) {
            throw invalidResponse("Carbon Intensity returned incomplete regional generation data");
        }
        long uniqueRegionCount = response.data().stream().map(RegionIdItemDto::regionid).distinct().count();
        if (uniqueRegionCount != response.data().size()) {
            throw invalidResponse("Carbon Intensity returned duplicate regional data");
        }
        List<RegionIdItemDto> matchingRegions = response.data().stream()
                .filter(item -> item.regionid() == ciRegionId)
                .toList();
        if (matchingRegions.isEmpty()) {
            throw invalidResponse("Carbon Intensity returned data for a different region");
        }
        if (matchingRegions.size() != 1) {
            throw invalidResponse("Carbon Intensity returned ambiguous regional data");
        }

        RegionIdItemDto item = matchingRegions.getFirst();
        if (item.data() == null) {
            throw invalidResponse("Carbon Intensity returned incomplete regional generation response");
        }
        List<GenerationIntervalDto> intervals = item.data().stream()
                .map(slot -> {
                    if (slot == null) return null;
                    return new GenerationIntervalDto(slot.from(), slot.to(), slot.generationmix());
                })
                .toList();
        return mapIntervals(intervals, from, to);
    }

    private List<GenerationSlot> mapIntervals(List<GenerationIntervalDto> intervals, Instant from, Instant to) {
        if (intervals == null) {
            throw invalidResponse("Carbon Intensity returned a missing interval list");
        }
        List<GenerationSlot> mapped = new ArrayList<>(intervals.size());
        int malformedIntervals = 0;
        for (GenerationIntervalDto interval : intervals) {
            try {
                mapped.add(GenerationSlotMapper.toDomain(interval));
            } catch (RuntimeException exception) {
                malformedIntervals++;
            }
        }
        GenerationSlotPolicy.Result normalized = GenerationSlotPolicy.normalize(mapped, from, to);
        int rejectedIntervals = malformedIntervals + normalized.rejectedIntervalCount();
        if (!intervals.isEmpty() && normalized.slots().isEmpty() && rejectedIntervals > 0) {
            throw invalidResponse("Carbon Intensity returned no valid generation intervals");
        }
        if (rejectedIntervals > 0 || normalized.duplicateCount() > 0 || normalized.outsideRangeCount() > 0) {
            log.warn("Filtered NESO generation response: rejected={}, duplicate={}, outsideRange={}, retained={}",
                    rejectedIntervals, normalized.duplicateCount(), normalized.outsideRangeCount(), normalized.slots().size());
        }
        return normalized.slots();
    }

    private void validateRange(Instant from, Instant to) {
        if (from == null || to == null || !to.isAfter(from)) {
            throw new IllegalArgumentException("Generation request range must be ordered");
        }
        if (from.getNano() != 0 || to.getNano() != 0
                || Math.floorMod(from.getEpochSecond(), 1800) != 0
                || Math.floorMod(to.getEpochSecond(), 1800) != 0) {
            throw new IllegalArgumentException("Generation request range must use half-hour boundaries");
        }
    }

    private DependencyUnavailableException invalidResponse(String message) {
        return new DependencyUnavailableException(message);
    }

    private <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
        try {
            return restTemplate.getForObject(url, responseType, uriVariables);
        } catch (RestClientException exception) {
            throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
        }
    }
}
