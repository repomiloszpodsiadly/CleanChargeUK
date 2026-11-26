package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlotPolicy;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.RegionIdIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper.GenerationSlotMapper;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Repository
public class CarbonIntensityEnergyDataAdapter implements EnergyDataPort {

    private static final Logger log = LoggerFactory.getLogger(CarbonIntensityEnergyDataAdapter.class);
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm'Z'")
            .withZone(ZoneOffset.UTC);

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;

    public CarbonIntensityEnergyDataAdapter(
            RestTemplate restTemplate,
            ObjectMapper objectMapper,
            CarbonApiProperties properties
    ) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.baseUrl = properties.baseUrl().toString().replaceAll("/+$", "");
    }

    @Override
    public List<GenerationSlot> getNationalGeneration(Instant from, Instant to) {
        validateRange(from, to);
        JsonNode response = getJson(baseUrl + "/generation/{from}/{to}", FORMATTER.format(from), FORMATTER.format(to));
        ArrayNode intervals = requiredDataArray(response,
                "Carbon Intensity returned an incomplete national generation response");
        return mapIntervals(intervals, false, from, to);
    }

    @Override
    public List<GenerationSlot> getCiRegionGeneration(int ciRegionId, Instant from, Instant to) {
        validateRange(from, to);
        CiRegion.fromId(ciRegionId);
        JsonNode response = getJson(baseUrl + "/regional/intensity/{from}/{to}/regionid/{regionid}",
                FORMATTER.format(from), FORMATTER.format(to), ciRegionId);
        if (response == null || !response.isObject()) {
            throw invalidResponse("Carbon Intensity returned an incomplete regional generation response");
        }

        JsonNode data = response.get("data");
        List<JsonNode> regions = new ArrayList<>();
        if (data != null && data.isObject()) {
            regions.add(data);
        } else if (data != null && data.isArray()) {
            data.forEach(regions::add);
        } else {
            throw invalidResponse("Carbon Intensity returned an incomplete regional generation response");
        }

        Set<Integer> regionIds = new HashSet<>();
        JsonNode matchingRegion = null;
        for (JsonNode region : regions) {
            if (region == null || !region.isObject()) {
                throw invalidResponse("Carbon Intensity returned malformed regional identity data");
            }
            JsonNode regionId = region.get("regionid");
            if (regionId == null || !(regionId.isInt() || regionId.isLong() || regionId.isBigInteger())) {
                throw invalidResponse("Carbon Intensity returned malformed regional identity data");
            }
            int id;
            try {
                id = regionId.bigIntegerValue().intValueExact();
            } catch (ArithmeticException exception) {
                throw invalidResponse("Carbon Intensity returned malformed regional identity data");
            }
            if (!regionIds.add(id)) {
                throw invalidResponse("Carbon Intensity returned duplicate regional data");
            }
            if (id == ciRegionId) matchingRegion = region;
        }
        if (matchingRegion == null) {
            throw invalidResponse("Carbon Intensity returned data for a different region");
        }

        JsonNode intervalData = matchingRegion.get("data");
        if (intervalData == null || !intervalData.isArray()) {
            throw invalidResponse("Carbon Intensity returned incomplete regional generation response");
        }
        return mapIntervals((ArrayNode) intervalData, true, from, to);
    }

    private List<GenerationSlot> mapIntervals(ArrayNode intervals, boolean regional, Instant from, Instant to) {
        List<GenerationSlot> mapped = new ArrayList<>(intervals.size());
        Set<Instant> malformedStarts = new HashSet<>();
        int malformedIntervals = 0;
        for (JsonNode intervalNode : intervals) {
            try {
                GenerationIntervalDto interval;
                if (regional) {
                    RegionIdIntervalDto regionalInterval = objectMapper.convertValue(intervalNode, RegionIdIntervalDto.class);
                    interval = regionalInterval == null ? null : new GenerationIntervalDto(
                            regionalInterval.from(), regionalInterval.to(), regionalInterval.generationmix());
                } else {
                    interval = objectMapper.convertValue(intervalNode, GenerationIntervalDto.class);
                }
                mapped.add(GenerationSlotMapper.toDomain(interval));
            } catch (JacksonException | IllegalArgumentException exception) {
                malformedIntervals++;
                observedStart(intervalNode).ifPresent(malformedStarts::add);
            }
        }

        int ambiguousIntervals = 0;
        List<GenerationSlot> isolated = new ArrayList<>(mapped.size());
        for (GenerationSlot slot : mapped) {
            if (malformedStarts.contains(slot.from().toInstant())) ambiguousIntervals++;
            else isolated.add(slot);
        }

        GenerationSlotPolicy.Result normalized = GenerationSlotPolicy.normalize(isolated, from, to);
        int rejectedIntervals = malformedIntervals + ambiguousIntervals + normalized.rejectedIntervalCount();
        if (!intervals.isEmpty() && normalized.slots().isEmpty() && rejectedIntervals > 0) {
            throw invalidResponse("Carbon Intensity returned no valid generation intervals");
        }
        if (rejectedIntervals > 0 || normalized.duplicateCount() > 0 || normalized.outsideRangeCount() > 0) {
            log.warn("Filtered NESO generation response: rejected={}, duplicate={}, outsideRange={}, retained={}",
                    rejectedIntervals, normalized.duplicateCount(), normalized.outsideRangeCount(), normalized.slots().size());
        }
        return normalized.slots();
    }

    private java.util.Optional<Instant> observedStart(JsonNode intervalNode) {
        if (intervalNode == null || !intervalNode.isObject()) return java.util.Optional.empty();
        JsonNode from = intervalNode.get("from");
        if (from == null || !from.isTextual()) return java.util.Optional.empty();
        try {
            return java.util.Optional.of(OffsetDateTime.parse(from.textValue()).toInstant());
        } catch (DateTimeParseException exception) {
            return java.util.Optional.empty();
        }
    }

    private ArrayNode requiredDataArray(JsonNode response, String errorMessage) {
        if (response == null || !response.isObject()) throw invalidResponse(errorMessage);
        JsonNode data = response.get("data");
        if (data == null || !data.isArray()) throw invalidResponse(errorMessage);
        return (ArrayNode) data;
    }

    private JsonNode getJson(String url, Object... uriVariables) {
        String body;
        try {
            body = restTemplate.getForObject(url, String.class, uriVariables);
        } catch (RestClientException exception) {
            throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
        }
        if (body == null || body.isBlank()) return null;
        try {
            return objectMapper.readTree(body);
        } catch (JacksonException exception) {
            throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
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
}
