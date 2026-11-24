package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.domain.RegionScope;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper.GenerationSlotMapper;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.*;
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
        String fromStr = FORMATTER.format(from);
        String toStr   = FORMATTER.format(to);

        String url = baseUrl + "/generation/{from}/{to}";
        GenerationApiResponse response = getForObject(url, GenerationApiResponse.class, fromStr, toStr);

        return mapIntervals(response == null ? null : response.data());
    }

    @Override
    public List<GenerationSlot> getRegionalGeneration(RegionScope region, Instant from, Instant to) {
        String path = switch (region) {
            case ENGLAND -> "england";
            case SCOTLAND -> "scotland";
            case WALES -> "wales";
            default -> throw new IllegalArgumentException("Region must be ENGLAND/SCOTLAND/WALES");
        };

        String fromStr = FORMATTER.format(from);
        String toStr   = FORMATTER.format(to);

        String url = baseUrl + "/regional/" + path + "/generation/{from}/{to}";
        RegionalGenerationApiResponse response = getForObject(url, RegionalGenerationApiResponse.class, fromStr, toStr);

        if (response == null || response.data() == null) {
            return List.of();
        }

        List<GenerationIntervalDto> intervals = response.data().stream()
                .map(interval -> {
                    if (interval == null || interval.regions() == null || interval.regions().isEmpty()
                            || interval.regions().get(0) == null) {
                        throw new DependencyUnavailableException("Carbon Intensity returned incomplete regional generation data");
                    }
                    return new GenerationIntervalDto(
                            interval.from(),
                            interval.to(),
                            interval.regions().get(0).generationmix()
                    );
                })
                .toList();

        return mapIntervals(intervals);
    }

    @Override
    public List<GenerationSlot> getCiRegionGeneration(int ciRegionId, Instant from, Instant to) {
        String fromStr = FORMATTER.format(from);
        String toStr   = FORMATTER.format(to);

        String url = baseUrl + "/regional/intensity/{from}/{to}/regionid/{regionid}";
        RegionIdApiResponse response = getForObject(url, RegionIdApiResponse.class, fromStr, toStr, ciRegionId);

        if (response == null || response.data() == null || response.data().data() == null) {
            return List.of();
        }

        RegionIdItemDto item = response.data();

        List<GenerationIntervalDto> intervals = item.data().stream()
                .map(slot -> {
                    if (slot == null) {
                        throw new DependencyUnavailableException("Carbon Intensity returned incomplete regional generation data");
                    }
                    return new GenerationIntervalDto(slot.from(), slot.to(), slot.generationmix());
                })
                .toList();
        return mapIntervals(intervals);
    }

    private List<GenerationSlot> mapIntervals(List<GenerationIntervalDto> intervals) {
        if (intervals == null) {
            return List.of();
        }
        try {
            return GenerationSlotMapper.toDomain(intervals);
        } catch (RuntimeException exception) {
            throw new DependencyUnavailableException("Carbon Intensity returned invalid generation data", exception);
        }
    }

    private <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
        try {
            return restTemplate.getForObject(url, responseType, uriVariables);
        } catch (RestClientException exception) {
            throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
        }
    }
}
