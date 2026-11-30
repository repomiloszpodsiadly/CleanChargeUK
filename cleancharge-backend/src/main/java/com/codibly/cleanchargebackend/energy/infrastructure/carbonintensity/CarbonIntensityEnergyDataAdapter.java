package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.RegionalEnergySlot;
import com.codibly.cleanchargebackend.energy.infrastructure.metrics.EnergyMetrics;
import com.codibly.cleanchargebackend.energy.infrastructure.resilience.RetryWaiter;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Repository
public class CarbonIntensityEnergyDataAdapter implements EnergyDataPort {

    private static final Logger log = LoggerFactory.getLogger(CarbonIntensityEnergyDataAdapter.class);
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm'Z'")
            .withZone(ZoneOffset.UTC);

    private final CarbonIntensityProviderClient providerClient;
    private final CarbonIntensityResponseMapper responseMapper;
    private final ObjectMapper objectMapper;
    private final EnergyMetrics metrics;

    @Autowired
    public CarbonIntensityEnergyDataAdapter(
            RestTemplate restTemplate,
            ObjectMapper objectMapper,
            CarbonApiProperties properties,
            Clock clock,
            RetryWaiter retryWaiter,
            EnergyMetrics metrics
    ) {
        this.providerClient = new CarbonIntensityProviderClient(
                restTemplate, objectMapper, properties, clock, retryWaiter, metrics);
        this.responseMapper = new CarbonIntensityResponseMapper(objectMapper, metrics);
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    public CarbonIntensityEnergyDataAdapter(RestTemplate restTemplate, ObjectMapper objectMapper,
                                             CarbonApiProperties properties, Clock clock, RetryWaiter retryWaiter) {
        this(restTemplate, objectMapper, properties, clock, retryWaiter, EnergyMetrics.noop());
    }

    /** Test convenience constructor; production uses the injected clock and bounded retry waiter. */
    public CarbonIntensityEnergyDataAdapter(RestTemplate restTemplate, ObjectMapper objectMapper,
                                            CarbonApiProperties properties) {
        this(restTemplate, objectMapper, properties, Clock.systemUTC(), delay -> { });
    }

    @Override
    public List<GenerationSlot> getNationalGeneration(Instant from, Instant to) {
        validateRange(from, to);
        JsonNode response = providerClient.getJson("/generation/{from}/{to}", "national_generation",
                FORMATTER.format(from), FORMATTER.format(to));
        return responseMapper.mapGeneration(responseMapper.requiredDataArray(response,
                "Carbon Intensity returned an incomplete national generation response"), from, to, "national generation");
    }

    @Override
    public List<CarbonIntensitySlot> getNationalCarbonIntensity(Instant from, Instant to) {
        validateRange(from, to);
        JsonNode response = providerClient.getJson("/intensity/{from}/{to}", "national_intensity",
                FORMATTER.format(from), FORMATTER.format(to));
        return responseMapper.mapIntensity(responseMapper.requiredDataArray(response,
                "Carbon Intensity returned an incomplete national intensity response"), from, to, "national intensity");
    }

    @Override
    public List<GenerationSlot> getCiRegionGeneration(int ciRegionId, Instant from, Instant to) {
        return responseMapper.mapGeneration(regionalIntervals(ciRegionId, from, to, "generation"),
                from, to, "regional generation");
    }

    @Override
    public List<CarbonIntensitySlot> getCiRegionCarbonIntensity(int ciRegionId, Instant from, Instant to) {
        return responseMapper.mapIntensity(regionalIntervals(ciRegionId, from, to, "intensity"),
                from, to, "regional intensity");
    }

    @Override
    public List<RegionalEnergySlot> getRegionalEnergyBatch(Instant from, Instant to) {
        validateRange(from, to);
        JsonNode response = providerClient.getJson("/regional/intensity/{from}/{to}", "regional_batch",
                FORMATTER.format(from), FORMATTER.format(to));
        ArrayNode intervals = responseMapper.requiredDataArray(
                response, "Carbon Intensity returned an incomplete regional batch response");
        Map<Integer, List<JsonNode>> byRegion = new HashMap<>();
        Map<Integer, Set<Instant>> malformedGenerationStarts = new HashMap<>();
        Map<Integer, Set<Instant>> malformedIntensityStarts = new HashMap<>();
        int malformedRows = 0;
        int structurallyValidDnoRows = 0;

        for (JsonNode interval : intervals) {
            Instant start = responseMapper.observedStart(interval).orElse(null);
            JsonNode end = interval == null ? null : interval.get("to");
            JsonNode regions = interval == null ? null : interval.get("regions");
            if (start == null || end == null || !end.isTextual() || regions == null || !regions.isArray()) {
                malformedRows++;
                continue;
            }
            if (regions.size() > CarbonIntensityResponseMapper.MAXIMUM_REGIONS_PER_INTERVAL) {
                malformedRows++;
                continue;
            }
            String toText = end.textValue();
            Set<Integer> idsInInterval = new HashSet<>();
            Map<Integer, List<JsonNode>> rowsById = new HashMap<>();
            for (JsonNode region : regions) {
                Integer id = exactRegionId(region == null ? null : region.get("regionid"));
                if (id == null) {
                    malformedRows++;
                    continue;
                }
                if (id < 1 || id > 14) continue; // Provider aggregates (15–18) are not DNO regions.
                idsInInterval.add(id);
                rowsById.computeIfAbsent(id, ignored -> new ArrayList<>()).add(region);
            }
            for (Map.Entry<Integer, List<JsonNode>> entry : rowsById.entrySet()) {
                int id = entry.getKey();
                if (!idsInInterval.contains(id) || entry.getValue().size() != 1) {
                    malformedRows += entry.getValue().size();
                    malformedGenerationStarts.computeIfAbsent(id, ignored -> new HashSet<>()).add(start);
                    malformedIntensityStarts.computeIfAbsent(id, ignored -> new HashSet<>()).add(start);
                    continue;
                }
                JsonNode row = entry.getValue().getFirst();
                ObjectNode metricInterval = objectMapper.createObjectNode();
                metricInterval.put("from", start.toString());
                metricInterval.put("to", toText);
                JsonNode mix = row.get("generationmix");
                if (mix != null) metricInterval.set("generationmix", mix);
                JsonNode intensity = row.get("intensity");
                if (intensity != null) metricInterval.set("intensity", intensity);
                byRegion.computeIfAbsent(id, ignored -> new ArrayList<>()).add(metricInterval);

                boolean generationUnavailable = responseMapper.isGenerationUnavailable(row);
                boolean validGeneration = responseMapper.hasValidGenerationPayload(metricInterval);
                if (!validGeneration) {
                    malformedGenerationStarts.computeIfAbsent(id, ignored -> new HashSet<>()).add(start);
                    if (!generationUnavailable) malformedRows++;
                }
                boolean intensityUnavailable = responseMapper.isIntensityUnavailable(row);
                boolean validIntensity = responseMapper.hasValidIntensityShape(metricInterval);
                if (!validIntensity) {
                    malformedIntensityStarts.computeIfAbsent(id, ignored -> new HashSet<>()).add(start);
                    if (!intensityUnavailable) malformedRows++;
                }
                if ((validGeneration || generationUnavailable) && (validIntensity || intensityUnavailable)) {
                    structurallyValidDnoRows++;
                }
            }
        }

        List<RegionalEnergySlot> result = new ArrayList<>();
        int rejected = malformedRows;
        for (int regionId = 1; regionId <= 14; regionId++) {
            List<JsonNode> regionIntervals = byRegion.getOrDefault(regionId, List.of());
            List<GenerationSlot> generation = responseMapper.mapGeneration(
                    regionIntervals, from, to, "regional batch generation",
                    malformedGenerationStarts.getOrDefault(regionId, Set.of()), false);
            List<CarbonIntensitySlot> intensity = responseMapper.mapIntensity(
                    regionIntervals, from, to, "regional batch intensity",
                    malformedIntensityStarts.getOrDefault(regionId, Set.of()), false);
            Map<Instant, GenerationSlot> generationByStart = new HashMap<>();
            Map<Instant, CarbonIntensitySlot> intensityByStart = new HashMap<>();
            generation.forEach(slot -> generationByStart.put(slot.from().toInstant(), slot));
            intensity.forEach(slot -> intensityByStart.put(slot.from(), slot));
            Set<Instant> generationRecoveryStarts = malformedGenerationStarts.getOrDefault(regionId, Set.of());
            if (!generationRecoveryStarts.isEmpty()) {
                recoverRegionalGeneration(regionId, generationRecoveryStarts, generationByStart);
            }
            Set<Instant> starts = new java.util.TreeSet<>();
            starts.addAll(generationByStart.keySet());
            starts.addAll(intensityByStart.keySet());
            for (Instant slotFrom : starts) {
                Instant slotTo = slotFrom.plusSeconds(1800);
                result.add(new RegionalEnergySlot(regionId, slotFrom, slotTo,
                        generationByStart.get(slotFrom), intensityByStart.get(slotFrom)));
            }
        }
        result.sort(Comparator.comparingInt(RegionalEnergySlot::regionId).thenComparing(RegionalEnergySlot::from));
        if (malformedRows > 0) {
            metrics.recordRejectedIntervals("regional_batch", malformedRows);
            log.warn("Filtered NESO regional batch response: malformedRows={}, retainedSlots={}", malformedRows, result.size());
        }
        if (!intervals.isEmpty() && malformedRows > 0 && result.isEmpty() && structurallyValidDnoRows == 0) {
            throw CarbonIntensityResponseMapper.invalidResponse(
                    "Carbon Intensity returned no usable DNO data in the regional batch");
        }
        return List.copyOf(result);
    }

    private void recoverRegionalGeneration(int regionId, Set<Instant> missingStarts,
                                           Map<Instant, GenerationSlot> generationByStart) {
        Instant from = missingStarts.stream().min(Comparator.naturalOrder()).orElseThrow();
        Instant to = missingStarts.stream().max(Comparator.naturalOrder()).orElseThrow().plusSeconds(1800);
        int recovered = 0;
        try {
            ArrayNode intervals = regionalIntervals(regionId, from, to, "generation");
            List<GenerationSlot> fallback = responseMapper.mapGeneration(intervals, from, to,
                    "regional fallback generation");
            for (GenerationSlot slot : fallback) {
                Instant start = slot.from().toInstant();
                if (missingStarts.contains(start) && !generationByStart.containsKey(start)) {
                    generationByStart.put(start, slot);
                    recovered++;
                }
            }
        } catch (DependencyUnavailableException exception) {
            log.warn("Regional generation fallback failed: regionId={}, missingIntervals={}",
                    regionId, missingStarts.size());
            return;
        }
        if (recovered < missingStarts.size()) {
            log.warn("Regional generation fallback was incomplete: regionId={}, recoveredIntervals={}, missingIntervals={}",
                    regionId, recovered, missingStarts.size());
        } else {
            log.info("Recovered missing regional generation intervals: regionId={}, recoveredIntervals={}",
                    regionId, recovered);
        }
    }

    private ArrayNode regionalIntervals(int regionId, Instant from, Instant to, String metric) {
        validateRange(from, to);
        CiRegion.fromId(regionId);
        JsonNode response = providerClient.getJson("/regional/intensity/{from}/{to}/regionid/{regionid}",
                "regional_" + metric,
                FORMATTER.format(from), FORMATTER.format(to), regionId);
        if (response == null || !response.isObject()) {
            throw CarbonIntensityResponseMapper.invalidResponse(
                    "Carbon Intensity returned an incomplete regional " + metric + " response");
        }
        JsonNode data = response.get("data");
        List<JsonNode> regions = new ArrayList<>();
        if (data != null && data.isObject()) regions.add(data);
        else if (data != null && data.isArray()) data.forEach(regions::add);
        else throw CarbonIntensityResponseMapper.invalidResponse(
                "Carbon Intensity returned an incomplete regional " + metric + " response");
        if (regions.size() > CarbonIntensityResponseMapper.MAXIMUM_REGIONS_PER_INTERVAL) {
            throw CarbonIntensityResponseMapper.invalidResponse("Carbon Intensity returned too many regional identities");
        }

        Set<Integer> seenIds = new HashSet<>();
        JsonNode matchingRegion = null;
        for (JsonNode region : regions) {
            Integer id = exactRegionId(region == null ? null : region.get("regionid"));
            if (id == null) throw CarbonIntensityResponseMapper.invalidResponse(
                    "Carbon Intensity returned malformed regional identity data");
            if (!seenIds.add(id)) throw CarbonIntensityResponseMapper.invalidResponse(
                    "Carbon Intensity returned duplicate regional data");
            if (id == regionId) matchingRegion = region;
        }
        if (matchingRegion == null) throw CarbonIntensityResponseMapper.invalidResponse(
                "Carbon Intensity returned data for a different region");
        JsonNode intervalData = matchingRegion.get("data");
        if (intervalData == null || !intervalData.isArray()) {
            throw CarbonIntensityResponseMapper.invalidResponse(
                    "Carbon Intensity returned incomplete regional " + metric + " response");
        }
        return (ArrayNode) intervalData;
    }

    private Integer exactRegionId(JsonNode id) {
        if (id == null || !(id.isInt() || id.isLong() || id.isBigInteger())) return null;
        try {
            return id.bigIntegerValue().intValueExact();
        } catch (ArithmeticException exception) {
            return null;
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

}
