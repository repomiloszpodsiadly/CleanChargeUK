package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.application.port.out.EnergyDataPort;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlotPolicy;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlotPolicy;
import com.codibly.cleanchargebackend.energy.domain.RegionalEnergySlot;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationMixDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper.CarbonIntensitySlotMapper;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.mapper.GenerationSlotMapper;
import com.codibly.cleanchargebackend.energy.infrastructure.resilience.ProviderOperationContext;
import com.codibly.cleanchargebackend.energy.infrastructure.resilience.RetryWaiter;
import com.codibly.cleanchargebackend.energy.infrastructure.metrics.EnergyMetrics;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import javax.net.ssl.SSLException;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.TreeMap;

@Repository
public class CarbonIntensityEnergyDataAdapter implements EnergyDataPort {

    private static final Logger log = LoggerFactory.getLogger(CarbonIntensityEnergyDataAdapter.class);
    private static final int MAXIMUM_INTERVALS_PER_REQUEST = 150;
    private static final int MAXIMUM_REGIONS_PER_INTERVAL = 18;
    private static final int MAXIMUM_FUEL_CATEGORIES_PER_INTERVAL = 32;
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm'Z'")
            .withZone(ZoneOffset.UTC);

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final CarbonApiProperties properties;
    private final Clock clock;
    private final RetryWaiter retryWaiter;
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
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.clock = clock;
        this.retryWaiter = retryWaiter;
        this.metrics = metrics;
        this.baseUrl = properties.baseUrl().toString().replaceAll("/+$", "");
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
        JsonNode response = getJson(baseUrl + "/generation/{from}/{to}", "national_generation",
                FORMATTER.format(from), FORMATTER.format(to));
        return mapGeneration(requiredDataArray(response,
                "Carbon Intensity returned an incomplete national generation response"), from, to, "national generation");
    }

    @Override
    public List<CarbonIntensitySlot> getNationalCarbonIntensity(Instant from, Instant to) {
        validateRange(from, to);
        JsonNode response = getJson(baseUrl + "/intensity/{from}/{to}", "national_intensity",
                FORMATTER.format(from), FORMATTER.format(to));
        return mapIntensity(requiredDataArray(response,
                "Carbon Intensity returned an incomplete national intensity response"), from, to, "national intensity");
    }

    @Override
    public List<GenerationSlot> getCiRegionGeneration(int ciRegionId, Instant from, Instant to) {
        return mapGeneration(regionalIntervals(ciRegionId, from, to, "generation"), from, to, "regional generation");
    }

    @Override
    public List<CarbonIntensitySlot> getCiRegionCarbonIntensity(int ciRegionId, Instant from, Instant to) {
        return mapIntensity(regionalIntervals(ciRegionId, from, to, "intensity"), from, to, "regional intensity");
    }

    @Override
    public List<RegionalEnergySlot> getRegionalEnergyBatch(Instant from, Instant to) {
        validateRange(from, to);
        JsonNode response = getJson(baseUrl + "/regional/intensity/{from}/{to}", "regional_batch",
                FORMATTER.format(from), FORMATTER.format(to));
        ArrayNode intervals = requiredDataArray(response, "Carbon Intensity returned an incomplete regional batch response");
        Map<Integer, List<JsonNode>> byRegion = new HashMap<>();
        Map<Integer, Set<Instant>> malformedGenerationStarts = new HashMap<>();
        Map<Integer, Set<Instant>> malformedIntensityStarts = new HashMap<>();
        int malformedRows = 0;
        int structurallyValidDnoRows = 0;

        for (JsonNode interval : intervals) {
            Instant start = observedStart(interval).orElse(null);
            JsonNode end = interval == null ? null : interval.get("to");
            JsonNode regions = interval == null ? null : interval.get("regions");
            if (start == null || end == null || !end.isTextual() || regions == null || !regions.isArray()) {
                malformedRows++;
                continue;
            }
            if (regions.size() > MAXIMUM_REGIONS_PER_INTERVAL) {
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

                boolean generationUnavailable = isGenerationUnavailable(row);
                boolean validGeneration = hasValidGenerationPayload(metricInterval);
                if (!validGeneration) {
                    malformedGenerationStarts.computeIfAbsent(id, ignored -> new HashSet<>()).add(start);
                    if (!generationUnavailable) malformedRows++;
                }
                boolean intensityUnavailable = isIntensityUnavailable(row);
                boolean validIntensity = hasValidIntensityShape(metricInterval);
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
            List<GenerationSlot> generation = mapGeneration(regionIntervals, from, to, "regional batch generation",
                    malformedGenerationStarts.getOrDefault(regionId, Set.of()), false);
            List<CarbonIntensitySlot> intensity = mapIntensity(regionIntervals, from, to, "regional batch intensity",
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
            throw invalidResponse("Carbon Intensity returned no usable DNO data in the regional batch");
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
            List<GenerationSlot> fallback = mapGeneration(intervals, from, to,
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
        JsonNode response = getJson(baseUrl + "/regional/intensity/{from}/{to}/regionid/{regionid}",
                "regional_" + metric,
                FORMATTER.format(from), FORMATTER.format(to), regionId);
        if (response == null || !response.isObject()) {
            throw invalidResponse("Carbon Intensity returned an incomplete regional " + metric + " response");
        }
        JsonNode data = response.get("data");
        List<JsonNode> regions = new ArrayList<>();
        if (data != null && data.isObject()) regions.add(data);
        else if (data != null && data.isArray()) data.forEach(regions::add);
        else throw invalidResponse("Carbon Intensity returned an incomplete regional " + metric + " response");
        if (regions.size() > MAXIMUM_REGIONS_PER_INTERVAL) {
            throw invalidResponse("Carbon Intensity returned too many regional identities");
        }

        Set<Integer> seenIds = new HashSet<>();
        JsonNode matchingRegion = null;
        for (JsonNode region : regions) {
            Integer id = exactRegionId(region == null ? null : region.get("regionid"));
            if (id == null) throw invalidResponse("Carbon Intensity returned malformed regional identity data");
            if (!seenIds.add(id)) throw invalidResponse("Carbon Intensity returned duplicate regional data");
            if (id == regionId) matchingRegion = region;
        }
        if (matchingRegion == null) throw invalidResponse("Carbon Intensity returned data for a different region");
        JsonNode intervalData = matchingRegion.get("data");
        if (intervalData == null || !intervalData.isArray()) {
            throw invalidResponse("Carbon Intensity returned incomplete regional " + metric + " response");
        }
        return (ArrayNode) intervalData;
    }

    private List<GenerationSlot> mapGeneration(ArrayNode intervals, Instant from, Instant to, String label) {
        return mapGeneration(intervals, from, to, label, Set.of(), true);
    }

    private List<GenerationSlot> mapGeneration(List<JsonNode> intervals, Instant from, Instant to, String label,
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

    private List<GenerationSlot> mapGeneration(ArrayNode intervals, Instant from, Instant to, String label,
                                               Set<Instant> preInvalidStarts, boolean failWhenAllInvalid) {
        List<JsonNode> nodes = new ArrayList<>(intervals.size());
        intervals.forEach(nodes::add);
        return mapGeneration(nodes, from, to, label, preInvalidStarts, failWhenAllInvalid);
    }

    private GenerationIntervalDto generationDto(JsonNode interval) {
        if (!hasValidGenerationShape(interval)) throw new IllegalArgumentException("Generation fields must use documented JSON types");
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

    private boolean hasValidGenerationPayload(JsonNode interval) {
        try {
            GenerationSlotMapper.toDomain(generationDto(interval));
            return true;
        } catch (JacksonException | IllegalArgumentException exception) {
            return false;
        }
    }

    private boolean isGenerationUnavailable(JsonNode region) {
        JsonNode generationmix = region == null ? null : region.get("generationmix");
        return generationmix == null || generationmix.isNull();
    }

    private List<CarbonIntensitySlot> mapIntensity(ArrayNode intervals, Instant from, Instant to, String label) {
        List<JsonNode> nodes = new ArrayList<>(intervals.size());
        intervals.forEach(nodes::add);
        return mapIntensity(nodes, from, to, label, Set.of(), true);
    }

    private List<CarbonIntensitySlot> mapIntensity(List<JsonNode> intervals, Instant from, Instant to, String label,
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

    private boolean hasValidIntensityShape(JsonNode interval) {
        try {
            CarbonIntensitySlotMapper.toDomain(interval);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private boolean isIntensityUnavailable(JsonNode region) {
        JsonNode intensity = region == null ? null : region.get("intensity");
        if (intensity == null || intensity.isNull()) return true;
        if (!intensity.isObject()) return false;
        JsonNode forecast = intensity.get("forecast");
        JsonNode actual = intensity.get("actual");
        return isUnavailableIntensityValue(forecast) && isUnavailableIntensityValue(actual);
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

    private java.util.Optional<Instant> observedStart(JsonNode interval) {
        if (interval == null || !interval.isObject()) return java.util.Optional.empty();
        JsonNode from = interval.get("from");
        if (from == null || !from.isTextual()) return java.util.Optional.empty();
        try {
            return java.util.Optional.of(OffsetDateTime.parse(from.textValue()).toInstant());
        } catch (DateTimeParseException exception) {
            return java.util.Optional.empty();
        }
    }

    private boolean hasValidIntensityShape(JsonNode row, Instant from, Instant to) {
        try {
            CarbonIntensitySlotMapper.toDomain(from.toString(), to.toString(), row.get("intensity"));
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private ArrayNode requiredDataArray(JsonNode response, String errorMessage) {
        if (response == null || !response.isObject()) throw invalidResponse(errorMessage);
        JsonNode data = response.get("data");
        if (data == null || !data.isArray()) throw invalidResponse(errorMessage);
        if (data.size() > MAXIMUM_INTERVALS_PER_REQUEST) throw invalidResponse(errorMessage);
        return (ArrayNode) data;
    }

    private JsonNode getJson(String url, String endpoint, Object... uriVariables) {
        Instant deadline = ProviderOperationContext.deadlineOr(clock.instant().plusSeconds(15));
        String body = getBodyWithRetry(url, endpoint, deadline, uriVariables);
        if (body == null || body.isBlank()) return null;
        try {
            return objectMapper.readTree(body);
        } catch (JacksonException exception) {
            throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
        }
    }

    private String getBodyWithRetry(String url, String endpoint, Instant deadline, Object... uriVariables) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            Instant now = clock.instant();
            Duration attemptBudget = properties.connectTimeout().plus(properties.readTimeout());
            if (!now.plus(attemptBudget).isBefore(deadline)) {
                throw new DependencyUnavailableException("Carbon Intensity operation deadline exceeded");
            }
            long startedAt = System.nanoTime();
            String outcome = "success";
            try {
                return restTemplate.getForObject(url, String.class, uriVariables);
            } catch (HttpStatusCodeException exception) {
                outcome = "http_error";
                int status = exception.getStatusCode().value();
                if (!isRetryableStatus(status) || attempt == 2 || !waitBeforeRetry(exception, deadline)) {
                    log.warn("Carbon Intensity request failed: status={}, attempts={}", status, attempt);
                    throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
                }
                log.warn("Retrying transient Carbon Intensity response: status={}, attempt={}", status, attempt);
            } catch (ResourceAccessException exception) {
                outcome = "transport_error";
                if (!isTransientTransport(exception) || attempt == 2 || !waitBeforeRetry(null, deadline)) {
                    log.warn("Carbon Intensity transport failed: attempts={}", attempt);
                    throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
                }
                log.warn("Retrying transient Carbon Intensity transport failure: attempt={}", attempt);
            } catch (RestClientException exception) {
                outcome = "client_error";
                throw new DependencyUnavailableException("Carbon Intensity service is unavailable", exception);
            } finally {
                metrics.recordProviderAttempt(endpoint, outcome,
                        Duration.ofNanos(Math.max(0, System.nanoTime() - startedAt)));
            }
        }
        throw new DependencyUnavailableException("Carbon Intensity service is unavailable");
    }

    private boolean waitBeforeRetry(HttpStatusCodeException exception, Instant deadline) {
        Instant now = clock.instant();
        if (!now.isBefore(deadline)) return false;
        Duration remaining = Duration.between(now, deadline);
        Duration delay = retryDelay(exception);
        Duration attemptBudget = properties.connectTimeout().plus(properties.readTimeout());
        if (delay.plus(attemptBudget).compareTo(remaining) >= 0) return false;
        try {
            retryWaiter.await(delay);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new DependencyUnavailableException("Carbon Intensity request was interrupted", interrupted);
        }
        return clock.instant().plus(attemptBudget).isBefore(deadline);
    }

    private Duration retryDelay(HttpStatusCodeException exception) {
        if (exception != null && exception.getResponseHeaders() != null) {
            String value = exception.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER);
            if (value != null) {
                try {
                    long seconds = Long.parseLong(value.trim());
                    if (seconds >= 0) return Duration.ofSeconds(seconds)
                            .plusMillis(ThreadLocalRandom.current().nextLong(0, 101));
                } catch (NumberFormatException ignored) {
                    try {
                        Instant retryAt = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                        Duration until = Duration.between(clock.instant(), retryAt);
                        if (!until.isNegative()) return until
                                .plusMillis(ThreadLocalRandom.current().nextLong(0, 101));
                    } catch (java.time.DateTimeException ignoredDate) {
                        // Invalid Retry-After uses the bounded local backoff below.
                    }
                }
            }
        }
        return Duration.ofMillis(100 + ThreadLocalRandom.current().nextLong(0, 101));
    }

    private boolean isRetryableStatus(int status) {
        return status == 429 || status == 502 || status == 503 || status == 504;
    }

    private boolean isTransientTransport(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SSLException) return false;
            if (cause instanceof SocketTimeoutException || cause instanceof ConnectException
                    || cause instanceof NoRouteToHostException || cause instanceof UnknownHostException
                    || cause instanceof SocketException) return true;
        }
        return false;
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

    private DependencyUnavailableException invalidResponse(String message) {
        return new DependencyUnavailableException(message);
    }
}
