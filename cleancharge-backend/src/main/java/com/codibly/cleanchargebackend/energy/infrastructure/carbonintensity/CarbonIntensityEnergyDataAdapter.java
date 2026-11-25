package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.domain.RegionScope;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper.GenerationSlotNormalizer;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper.GenerationSlotMapper;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.*;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;

import org.springframework.stereotype.Repository;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Repository
public class CarbonIntensityEnergyDataAdapter implements EnergyDataPort {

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
    public List<GenerationSlot> getRegionalGeneration(RegionScope region, Instant from, Instant to) {
        int regionId = switch (region) {
            case ENGLAND -> CiRegion.ENGLAND.getId();
            case SCOTLAND -> CiRegion.SCOTLAND.getId();
            case WALES -> CiRegion.WALES.getId();
            default -> throw new IllegalArgumentException("Region must be ENGLAND/SCOTLAND/WALES");
        };
        return getCiRegionGeneration(regionId, from, to);
    }

    @Override
    public List<GenerationSlot> getCiRegionGeneration(int ciRegionId, Instant from, Instant to) {
        validateRange(from, to);
        CiRegion expectedRegion = CiRegion.fromId(ciRegionId);
        String fromStr = FORMATTER.format(from);
        String toStr   = FORMATTER.format(to);

        String url = baseUrl + "/regional/intensity/{from}/{to}/regionid/{regionid}";
        RegionIdApiResponse response = getForObject(url, RegionIdApiResponse.class, fromStr, toStr, ciRegionId);

        if (response == null || response.data() == null || response.data().data() == null) {
            throw invalidResponse("Carbon Intensity returned an incomplete regional generation response");
        }

        RegionIdItemDto item = response.data();
        if (item.regionid() != ciRegionId) {
            throw invalidResponse("Carbon Intensity returned data for a different region");
        }
        if (item.shortname() != null && !expectedRegion.getShortName().equalsIgnoreCase(item.shortname().trim())) {
            throw invalidResponse("Carbon Intensity returned unexpected region metadata");
        }

        List<GenerationIntervalDto> intervals = item.data().stream()
                .map(slot -> {
                    if (slot == null) {
                        throw new DependencyUnavailableException("Carbon Intensity returned incomplete regional generation data");
                    }
                    return new GenerationIntervalDto(slot.from(), slot.to(), slot.generationmix());
                })
                .toList();
        return mapIntervals(intervals, from, to);
    }

    private List<GenerationSlot> mapIntervals(List<GenerationIntervalDto> intervals, Instant from, Instant to) {
        if (intervals == null) {
            throw invalidResponse("Carbon Intensity returned a missing interval list");
        }
        try {
            List<GenerationSlot> slots = GenerationSlotMapper.toDomain(intervals);
            return GenerationSlotNormalizer.normalize(slots, from, to);
        } catch (RuntimeException exception) {
            throw new DependencyUnavailableException("Carbon Intensity returned invalid generation data", exception);
        }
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
