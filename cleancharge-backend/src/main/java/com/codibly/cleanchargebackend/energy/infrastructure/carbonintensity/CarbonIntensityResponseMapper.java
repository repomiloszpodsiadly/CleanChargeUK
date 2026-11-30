package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlotPolicy;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlotPolicy;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper.CarbonIntensitySlotMapper;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper.GenerationSlotMapper;
import com.codibly.cleanchargebackend.energy.infrastructure.metrics.EnergyMetrics;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Validates, normalizes, and maps Carbon Intensity response payloads. */
final class CarbonIntensityResponseMapper {

    static final int MAXIMUM_INTERVALS_PER_REQUEST = 150;
    static final int MAXIMUM_REGIONS_PER_INTERVAL = 18;

    private static final Logger log = LoggerFactory.getLogger(CarbonIntensityResponseMapper.class);
    private static final int MAXIMUM_FUEL_CATEGORIES_PER_INTERVAL = 32;

    private final ObjectMapper objectMapper;
    private final EnergyMetrics metrics;

    CarbonIntensityResponseMapper(ObjectMapper objectMapper, EnergyMetrics metrics) {
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    ArrayNode requiredDataArray(JsonNode response, String errorMessage) {
        if (response == null || !response.isObject()) throw invalidResponse(errorMessage);
        JsonNode data = response.get("data");
        if (data == null || !data.isArray() || data.size() > MAXIMUM_INTERVALS_PER_REQUEST) {
            throw invalidResponse(errorMessage);
        }
        return (ArrayNode) data;
    }

    List<GenerationSlot> mapGeneration(ArrayNode intervals, Instant from, Instant to, String label) {
        return mapGeneration(intervals, from, to, label, Set.of(), true);
    }

    List<GenerationSlot> mapGeneration(List<JsonNode> intervals, Instant from, Instant to, String label,
                                       Set<Instant> preInvalidStarts, boolean failWhenAllInvalid) {
        List<GenerationSlot> mapped = new ArrayList<>(intervals.size());
        Set<Instant> malformedStarts = new HashSet<>(preInvalidStarts);
        int malformedIntervals = 0;
        for (JsonNode node : intervals) {
            try {
                GenerationSlot slot = GenerationSlotMapper.toDomain(generationDto(node));
                if (malformedStarts.contains(slot.from().toInstant())) continue;
                mapped.add(slot);
            } catch (JacksonException | IllegalArgumentException exception) {
                malformedIntervals++;
                observedStart(node).ifPresent(malformedStarts::add);
            }
        }
        List<GenerationSlot> isolated = mapped.stream()
                .filter(slot -> !malformedStarts.contains(slot.from().toInstant())).toList();
        GenerationSlotPolicy.Result normalized = GenerationSlotPolicy.normalize(isolated, from, to);
        int rejected = malformedIntervals + normalized.rejectedIntervalCount();
        if (failWhenAllInvalid && !intervals.isEmpty() && normalized.slots().isEmpty() && rejected > 0) {
            throw invalidResponse("Carbon Intensity returned no valid " + metricName(label) + " intervals");
        }
        logFiltered(label, rejected, normalized.duplicateCount(), normalized.outsideRangeCount(), normalized.slots().size());
        return normalized.slots();
    }

    List<GenerationSlot> mapGeneration(ArrayNode intervals, Instant from, Instant to, String label,
                                       Set<Instant> preInvalidStarts, boolean failWhenAllInvalid) {
        List<JsonNode> nodes = new ArrayList<>(intervals.size());
        intervals.forEach(nodes::add);
        return mapGeneration(nodes, from, to, label, preInvalidStarts, failWhenAllInvalid);
    }

    boolean hasValidGenerationPayload(JsonNode interval) {
        try {
            GenerationSlotMapper.toDomain(generationDto(interval));
            return true;
        } catch (JacksonException | IllegalArgumentException exception) {
            return false;
        }
    }

    boolean isGenerationUnavailable(JsonNode region) {
        JsonNode generationmix = region == null ? null : region.get("generationmix");
        return generationmix == null || generationmix.isNull();
    }

    List<CarbonIntensitySlot> mapIntensity(ArrayNode intervals, Instant from, Instant to, String label) {
        List<JsonNode> nodes = new ArrayList<>(intervals.size());
        intervals.forEach(nodes::add);
        return mapIntensity(nodes, from, to, label, Set.of(), true);
    }

    List<CarbonIntensitySlot> mapIntensity(List<JsonNode> intervals, Instant from, Instant to, String label,
                                           Set<Instant> preInvalidStarts, boolean failWhenAllInvalid) {
        List<CarbonIntensitySlot> mapped = new ArrayList<>(intervals.size());
        Set<Instant> malformedStarts = new HashSet<>(preInvalidStarts);
        int malformed = 0;
        for (JsonNode node : intervals) {
            try {
                CarbonIntensitySlot slot = CarbonIntensitySlotMapper.toDomain(node);
                if (!malformedStarts.contains(slot.from())) mapped.add(slot);
            } catch (IllegalArgumentException exception) {
                malformed++;
                observedStart(node).ifPresent(malformedStarts::add);
            }
        }
        List<CarbonIntensitySlot> isolated = mapped.stream()
                .filter(slot -> !malformedStarts.contains(slot.from())).toList();
        CarbonIntensitySlotPolicy.Result normalized = CarbonIntensitySlotPolicy.normalize(isolated, from, to);
        int rejected = malformed + normalized.rejectedIntervalCount();
        if (failWhenAllInvalid && !intervals.isEmpty() && normalized.slots().isEmpty()
                && rejected + normalized.outsideRangeCount() > 0) {
            throw invalidResponse("Carbon Intensity returned no valid " + metricName(label) + " intervals");
        }
        logFiltered(label, rejected, normalized.duplicateCount(), normalized.outsideRangeCount(), normalized.slots().size());
        return normalized.slots();
    }

    boolean hasValidIntensityShape(JsonNode interval) {
        try {
            CarbonIntensitySlotMapper.toDomain(interval);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    boolean isIntensityUnavailable(JsonNode region) {
        JsonNode intensity = region == null ? null : region.get("intensity");
        if (intensity == null || intensity.isNull()) return true;
        if (!intensity.isObject()) return false;
        return isUnavailableIntensityValue(intensity.get("forecast"))
                && isUnavailableIntensityValue(intensity.get("actual"));
    }

    java.util.Optional<Instant> observedStart(JsonNode interval) {
        if (interval == null || !interval.isObject()) return java.util.Optional.empty();
        JsonNode from = interval.get("from");
        if (from == null || !from.isTextual()) return java.util.Optional.empty();
        try {
            return java.util.Optional.of(OffsetDateTime.parse(from.textValue()).toInstant());
        } catch (DateTimeParseException exception) {
            return java.util.Optional.empty();
        }
    }

    static DependencyUnavailableException invalidResponse(String message) {
        return new DependencyUnavailableException(message);
    }

    private GenerationIntervalDto generationDto(JsonNode interval) {
        if (!hasValidGenerationShape(interval)) {
            throw new IllegalArgumentException("Generation fields must use documented JSON types");
        }
        return objectMapper.convertValue(interval, GenerationIntervalDto.class);
    }

    private boolean hasValidGenerationShape(JsonNode interval) {
        if (interval == null || !interval.isObject()) return false;
        JsonNode from = interval.get("from");
        JsonNode to = interval.get("to");
        JsonNode mix = interval.get("generationmix");
        if (from == null || !from.isTextual() || to == null || !to.isTextual() || mix == null || !mix.isArray()
                || mix.size() > MAXIMUM_FUEL_CATEGORIES_PER_INTERVAL) return false;
        for (JsonNode fuel : mix) {
            if (fuel == null || !fuel.isObject()) return false;
            JsonNode name = fuel.get("fuel");
            JsonNode percentage = fuel.get("perc");
            if (name == null || !name.isTextual() || percentage == null || !percentage.isNumber()) return false;
        }
        return true;
    }

    private boolean isUnavailableIntensityValue(JsonNode value) {
        return value == null || value.isNull();
    }

    private void logFiltered(String label, int rejected, int duplicates, int outside, int retained) {
        if (rejected > 0 || duplicates > 0 || outside > 0) {
            metrics.recordRejectedIntervals(metricEndpoint(label), rejected + duplicates + outside);
            log.warn("Filtered NESO {} response: rejected={}, duplicate={}, outsideRange={}, retained={}",
                    label, rejected, duplicates, outside, retained);
        }
    }

    private String metricEndpoint(String label) {
        String normalized = label.toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("regional batch")) return "regional_batch";
        if (normalized.contains("regional") && normalized.contains("intensity")) return "regional_intensity";
        if (normalized.contains("regional")) return "regional_generation";
        if (normalized.contains("intensity")) return "national_intensity";
        return "national_generation";
    }

    private String metricName(String label) {
        return label.toLowerCase(java.util.Locale.ROOT).contains("intensity") ? "intensity" : "generation";
    }
}
