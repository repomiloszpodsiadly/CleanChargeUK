package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.RegionalEnergySlot;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationMixDto;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CarbonIntensityEnergyDataAdapterTest {

    private static final Instant FROM = Instant.parse("2025-01-01T10:00:00Z");
    private static final Instant TO = Instant.parse("2025-01-01T11:00:00Z");
    private static final String NATIONAL_URL = "http://carbon/generation/{from}/{to}";
    private static final String REGIONAL_URL = "http://carbon/regional/intensity/{from}/{to}/regionid/{regionid}";
    private static final String NATIONAL_INTENSITY_URL = "http://carbon/intensity/{from}/{to}";
    private static final String REGIONAL_BATCH_URL = "http://carbon/regional/intensity/{from}/{to}";

    private RestTemplate restTemplate;
    private CarbonIntensityEnergyDataAdapter adapter;

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        adapter = new CarbonIntensityEnergyDataAdapter(restTemplate, new ObjectMapper(), new CarbonApiProperties(
                URI.create("http://carbon"), Duration.ofSeconds(2), Duration.ofSeconds(5)
        ));
    }

    @Test
    void getNationalGenerationUsesDocumentedRouteAndNormalizesSlots() {
        GenerationIntervalDto first = interval("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z");
        GenerationIntervalDto second = interval("2025-01-01T10:30:00Z", "2025-01-01T11:00:00Z");
        GenerationIntervalDto before = interval("2025-01-01T09:30:00Z", "2025-01-01T10:00:00Z");
        GenerationIntervalDto after = interval("2025-01-01T11:00:00Z", "2025-01-01T11:30:00Z");
        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(generationResponse(second, before, first, first, after));

        List<GenerationSlot> result = adapter.getNationalGeneration(FROM, TO);

        assertThat(result).hasSize(2);
        assertThat(result).extracting(GenerationSlot::from)
                .containsExactly(OffsetDateTime.parse("2025-01-01T10:00:00Z"), OffsetDateTime.parse("2025-01-01T10:30:00Z"));
        assertThat(result.get(0).fuelShare()).containsEntry(FuelType.GAS, 43.6);
        verify(restTemplate).getForObject(eq(NATIONAL_URL), eq(String.class),
                eq("2025-01-01T10:00Z"), eq("2025-01-01T11:00Z"));
    }

    @Test
    void validEmptyResponseIsDifferentFromMissingResponseData() {
        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(generationResponse());
        assertThat(adapter.getNationalGeneration(FROM, TO)).isEmpty();

        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(null);
        assertThatThrownBy(() -> adapter.getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("incomplete national");

        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn("{\"data\":{}}");
        assertThatThrownBy(() -> adapter.getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("incomplete national");

        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn("{\"data\":null}");
        assertThatThrownBy(() -> adapter.getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("incomplete national");
    }

    @Test
    void preservesAValidPartialResponseForCoverageCalculation() {
        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(generationResponse(interval("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z")));

        List<GenerationSlot> result = adapter.getNationalGeneration(FROM, TO);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().from()).isEqualTo(OffsetDateTime.parse("2025-01-01T10:00:00Z"));
    }

    @Test
    void wrapsTransportFailuresWithoutExposingUpstreamDetails() {
        when(restTemplate.getForObject(anyString(), eq(String.class), any(), any()))
                .thenThrow(new ResourceAccessException("upstream token must remain hidden"));

        assertThatThrownBy(() -> adapter.getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessage("Carbon Intensity service is unavailable")
                .hasMessageNotContaining("token");
    }

    @Test
    void treatsMalformedJsonAsAProviderFailure() {
        when(restTemplate.getForObject(anyString(), eq(String.class), any(), any()))
                .thenReturn("{malformed JSON with private response data");

        assertThatThrownBy(() -> adapter.getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessage("Carbon Intensity service is unavailable")
                .hasMessageNotContaining("private response data");
    }

    @Test
    void canonicalDnoRegionsUseTheirNumericProviderIds() {
        when(restTemplate.getForObject(eq(REGIONAL_URL), eq(String.class), anyString(), anyString(), any()))
                .thenAnswer(invocation -> {
                    int regionId = (int) invocation.getArgument(4);
                    CiRegion region = CiRegion.fromId(regionId);
                    return regionResponse(regionId, region.getShortName(), List.of(
                            intervalDto("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z")
                    ));
                });

        assertThat(adapter.getCiRegionGeneration(CiRegion.NORTH_WALES.getId(), FROM, TO)).hasSize(1);
        assertThat(adapter.getCiRegionGeneration(CiRegion.LONDON.getId(), FROM, TO)).hasSize(1);
        assertThat(adapter.getCiRegionGeneration(CiRegion.SOUTH_EAST_ENGLAND.getId(), FROM, TO)).hasSize(1);

        verify(restTemplate).getForObject(eq(REGIONAL_URL), eq(String.class),
                eq("2025-01-01T10:00Z"), eq("2025-01-01T11:00Z"), eq(6));
        verify(restTemplate).getForObject(eq(REGIONAL_URL), eq(String.class),
                eq("2025-01-01T10:00Z"), eq("2025-01-01T11:00Z"), eq(13));
        verify(restTemplate).getForObject(eq(REGIONAL_URL), eq(String.class),
                eq("2025-01-01T10:00Z"), eq("2025-01-01T11:00Z"), eq(14));
    }

    @Test
    void rejectsMismatchedRegionIdAndAcceptsAuthenticDescriptiveMetadata() {
        when(restTemplate.getForObject(eq(REGIONAL_URL), eq(String.class), anyString(), anyString(), any()))
                .thenReturn(regionResponse(2, CiRegion.SOUTH_SCOTLAND.getShortName(), List.of()));
        assertThatThrownBy(() -> adapter.getCiRegionGeneration(1, FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("different region");

        when(restTemplate.getForObject(eq(REGIONAL_URL), eq(String.class), anyString(), anyString(), any()))
                .thenReturn(regionResponse(6, "North Wales & Merseyside", List.of(
                        intervalDto("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z")
                )));
        assertThat(adapter.getCiRegionGeneration(6, FROM, TO)).hasSize(1);
    }

    @Test
    void rejectsDuplicateRegionEntriesInsteadOfSelectingByPosition() {
        when(restTemplate.getForObject(eq(REGIONAL_URL), eq(String.class), anyString(), anyString(), any()))
                .thenReturn("{\"data\":[{\"regionid\":6,\"data\":[]},{\"regionid\":6,\"data\":[]}]}");

        assertThatThrownBy(() -> adapter.getCiRegionGeneration(6, FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("duplicate");
    }

    @Test
    void emptyRegionalIntervalListIsAValidEmptyResult() {
        when(restTemplate.getForObject(eq(REGIONAL_URL), eq(String.class), anyString(), anyString(), any()))
                .thenReturn(regionResponse(1, CiRegion.NORTH_SCOTLAND.getShortName(), List.of()));

        assertThat(adapter.getCiRegionGeneration(1, FROM, TO)).isEmpty();
    }

    @Test
    void invalidProviderIntervalIsAProviderFailureWhenNoValidIntervalRemains() {
        GenerationIntervalDto invalid = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z", List.of()
        );
        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(generationResponse(invalid));

        assertThatThrownBy(() -> adapter.getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessage("Carbon Intensity returned no valid generation intervals");
    }

    @Test
    void preservesValidIntervalsWhenOneProviderIntervalIsMalformed() {
        GenerationIntervalDto invalid = new GenerationIntervalDto(
                "2025-01-01T10:30:00Z", "2025-01-01T11:00:00Z", List.of()
        );
        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(generationResponse(interval("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z"), invalid));

        List<GenerationSlot> result = adapter.getNationalGeneration(FROM, TO);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().from()).isEqualTo(OffsetDateTime.parse("2025-01-01T10:00:00Z"));
    }

    @Test
    void nationalIntensityKeepsZeroAndDoesNotCoerceStringsOrDiscardTheOtherMetric() {
        when(restTemplate.getForObject(eq(NATIONAL_INTENSITY_URL), eq(String.class), anyString(), anyString()))
                .thenReturn("""
                        {"data":[
                          {"from":"2025-01-01T10:00Z","to":"2025-01-01T10:30Z","intensity":{"forecast":"100","actual":0}},
                          {"from":"2025-01-01T10:30Z","to":"2025-01-01T11:00Z","intensity":{"forecast":0,"actual":null}}
                        ]}
                        """);

        List<CarbonIntensitySlot> result = adapter.getNationalCarbonIntensity(FROM, TO);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).forecast()).isNull();
        assertThat(result.get(0).actual()).isEqualByComparingTo("0");
        assertThat(result.get(1).forecast()).isEqualByComparingTo("0");
        assertThat(result.get(1).actual()).isNull();
        verify(restTemplate).getForObject(eq(NATIONAL_INTENSITY_URL), eq(String.class),
                eq("2025-01-01T10:00Z"), eq("2025-01-01T11:00Z"));
    }

    @Test
    void regionalBatchFiltersAggregatesAndKeepsEachValidMetricAndRegionIndependently() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode response = mapper.createObjectNode();
        ArrayNode intervals = mapper.createArrayNode();
        ObjectNode interval = mapper.createObjectNode();
        interval.put("from", "2025-01-01T10:00Z");
        interval.put("to", "2025-01-01T10:30Z");
        ArrayNode regions = mapper.createArrayNode();
        for (int id = 1; id <= 18; id++) {
            if (id == 4) continue; // provider can omit an unavailable DNO
            ObjectNode region = mapper.createObjectNode();
            region.put("regionid", id);
            region.put("dnoregion", "provider name");
            region.put("shortname", "provider label");
            region.set("generationmix", mixNode(mapper));
            ObjectNode intensity = mapper.createObjectNode();
            intensity.put("forecast", 0);
            region.set("intensity", intensity);
            if (id == 1) {
                ((ObjectNode) region.path("generationmix").get(0)).put("perc", "not-a-number");
            }
            if (id == 2) {
                intensity.put("forecast", "not-a-number");
                intensity.put("actual", 80);
            }
            regions.add(region);
        }
        interval.set("regions", regions);
        intervals.add(interval);
        response.set("data", intervals);
        when(restTemplate.getForObject(eq(REGIONAL_BATCH_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(json(response));

        List<RegionalEnergySlot> result = adapter.getRegionalEnergyBatch(FROM, FROM.plus(Duration.ofMinutes(30)));

        assertThat(result).hasSize(13);
        assertThat(result).extracting(RegionalEnergySlot::regionId).doesNotContain(4, 15, 16, 17, 18);
        RegionalEnergySlot region1 = result.stream().filter(slot -> slot.regionId() == 1).findFirst().orElseThrow();
        assertThat(region1.generation()).isNull();
        assertThat(region1.carbonIntensity().forecast()).isEqualByComparingTo("0");
        RegionalEnergySlot region2 = result.stream().filter(slot -> slot.regionId() == 2).findFirst().orElseThrow();
        assertThat(region2.generation()).isNotNull();
        assertThat(region2.carbonIntensity().forecast()).isNull();
        assertThat(region2.carbonIntensity().actual()).isEqualByComparingTo("80");
        verify(restTemplate).getForObject(eq(REGIONAL_BATCH_URL), eq(String.class),
                eq("2025-01-01T10:00Z"), eq("2025-01-01T10:30Z"));
    }

    @Test
    void regionalBatchAcceptsAllFourteenDnoRegionsInOneProviderCall() {
        List<Map<String, Object>> regions = new ArrayList<>();
        for (int id = 1; id <= 14; id++) {
            regions.add(Map.of("regionid", id, "generationmix", fullMix(),
                    "intensity", Map.of("forecast", id)));
        }
        String interval = json(Map.of("data", List.of(Map.of(
                "from", "2025-01-01T10:00Z", "to", "2025-01-01T10:30Z", "regions", regions))));
        when(restTemplate.getForObject(eq(REGIONAL_BATCH_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(interval);

        List<RegionalEnergySlot> result = adapter.getRegionalEnergyBatch(FROM, FROM.plus(Duration.ofMinutes(30)));

        assertThat(result).hasSize(14);
        assertThat(result).extracting(RegionalEnergySlot::regionId).containsExactly(1, 2, 3, 4, 5, 6, 7,
                8, 9, 10, 11, 12, 13, 14);
        verify(restTemplate).getForObject(eq(REGIONAL_BATCH_URL), eq(String.class),
                eq("2025-01-01T10:00Z"), eq("2025-01-01T10:30Z"));
    }

    @Test
    void regionalBatchAcceptsRoundedCleanShareSlightlyAboveOneHundredPercent() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode response = mapper.createObjectNode();
        ArrayNode intervals = mapper.createArrayNode();
        ObjectNode interval = mapper.createObjectNode();
        interval.put("from", "2025-01-01T10:00Z");
        interval.put("to", "2025-01-01T10:30Z");
        ArrayNode regions = mapper.createArrayNode();
        for (int id = 1; id <= 14; id++) {
            ObjectNode region = mapper.createObjectNode();
            region.put("regionid", id);
            region.set("generationmix", mixNode(mapper,
                    id == 1 ? roundedAllCleanMix() : fullMix()));
            ObjectNode intensity = mapper.createObjectNode();
            intensity.put("forecast", 50);
            region.set("intensity", intensity);
            regions.add(region);
        }
        interval.set("regions", regions);
        intervals.add(interval);
        response.set("data", intervals);
        when(restTemplate.getForObject(eq(REGIONAL_BATCH_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(json(response));

        List<RegionalEnergySlot> result = adapter.getRegionalEnergyBatch(FROM, FROM.plus(Duration.ofMinutes(30)));

        RegionalEnergySlot northScotland = result.stream().filter(slot -> slot.regionId() == 1).findFirst().orElseThrow();
        assertThat(northScotland.generation()).isNotNull();
        assertThat(northScotland.generation().fuelShare())
                .containsEntry(FuelType.WIND, 100.0)
                .containsEntry(FuelType.SOLAR, 0.1);
        assertThat(northScotland.generation().cleanEnergyPercentage()).isEqualTo(100.0);
    }

    @Test
    void recoversMissingBatchGenerationFromTheSingleRegionEndpoint() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode response = mapper.createObjectNode();
        ArrayNode intervals = mapper.createArrayNode();
        ObjectNode interval = mapper.createObjectNode();
        interval.put("from", "2025-01-01T10:00Z");
        interval.put("to", "2025-01-01T10:30Z");
        ArrayNode regions = mapper.createArrayNode();
        for (int id = 1; id <= 14; id++) {
            ObjectNode region = mapper.createObjectNode();
            region.put("regionid", id);
            if (id == 1) region.putNull("generationmix");
            else region.set("generationmix", mixNode(mapper));
            ObjectNode intensity = mapper.createObjectNode();
            intensity.put("forecast", 50);
            region.set("intensity", intensity);
            regions.add(region);
        }
        interval.set("regions", regions);
        intervals.add(interval);
        response.set("data", intervals);

        when(restTemplate.getForObject(eq(REGIONAL_BATCH_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(json(response));
        when(restTemplate.getForObject(eq(REGIONAL_URL), eq(String.class), anyString(), anyString(), any()))
                .thenReturn(regionResponse(1, "North Scotland", List.of(Map.of(
                        "from", "2025-01-01T10:00Z",
                        "to", "2025-01-01T10:30Z",
                        "generationmix", fullMix()))));

        List<RegionalEnergySlot> result = adapter.getRegionalEnergyBatch(FROM, FROM.plus(Duration.ofMinutes(30)));

        RegionalEnergySlot recovered = result.stream().filter(slot -> slot.regionId() == 1).findFirst().orElseThrow();
        assertThat(recovered.generation()).isNotNull();
        assertThat(recovered.generation().fuelShare()).containsKey(FuelType.WIND);
        assertThat(recovered.carbonIntensity().forecast()).isEqualByComparingTo("50");
        verify(restTemplate).getForObject(eq(REGIONAL_URL), eq(String.class),
                eq("2025-01-01T10:00Z"), eq("2025-01-01T10:30Z"), eq(1));
    }

    @Test
    void emptyRegionalBatchIsAValidEmptyProviderResult() {
        when(restTemplate.getForObject(eq(REGIONAL_BATCH_URL), eq(String.class), anyString(), anyString()))
                .thenReturn("{\"data\":[]}");

        assertThat(adapter.getRegionalEnergyBatch(FROM, FROM.plus(Duration.ofMinutes(30)))).isEmpty();
    }

    @Test
    void structurallyValidRegionalBatchWithUnavailableMetricsIsNotAProviderFailure() {
        when(restTemplate.getForObject(eq(REGIONAL_BATCH_URL), eq(String.class), anyString(), anyString()))
                .thenReturn("""
                        {"data":[{"from":"2025-01-01T10:00Z","to":"2025-01-01T10:30Z","regions":[
                          {"regionid":1,"generationmix":null,"intensity":{"forecast":null,"actual":null}}
                        ]}]}
                        """);

        assertThat(adapter.getRegionalEnergyBatch(FROM, FROM.plus(Duration.ofMinutes(30)))).isEmpty();
    }

    @Test
    void rejectsWhollyCorruptedNonemptyRegionalBatches() {
        when(restTemplate.getForObject(eq(REGIONAL_BATCH_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(
                        "{\"data\":[{\"unexpected\":\"invalid interval\"}]}",
                        """
                                {"data":[{"from":"2025-01-01T10:00Z","to":"2025-01-01T10:30Z",
                                  "regions":"invalid"}]}
                                """,
                        """
                                {"data":[{"from":"2025-01-01T10:00Z","to":"2025-01-01T10:30Z","regions":[
                                  {"regionid":"1","generationmix":[],"intensity":{"forecast":0}}
                                ]}]}
                                """,
                        """
                                {"data":[{"from":"2025-01-01T10:00Z","to":"2025-01-01T10:30Z","regions":[
                                  {"regionid":1,"generationmix":[],"intensity":{"forecast":null,"actual":null}}
                                ]}]}
                                """,
                        """
                                {"data":[{"from":"2025-01-01T10:00Z","to":"2025-01-01T10:30Z","regions":[
                                  {"regionid":1,"generationmix":[],"intensity":{"forecast":null,"actual":null}},
                                  {"regionid":1,"generationmix":[],"intensity":{"forecast":null,"actual":null}}
                                ]}]}
                                """);

        for (int response = 0; response < 5; response++) {
            assertThatThrownBy(() -> adapter.getRegionalEnergyBatch(FROM, FROM.plus(Duration.ofMinutes(30))))
                    .isInstanceOf(DependencyUnavailableException.class)
                    .hasMessageContaining("no usable DNO data");
        }
    }

    private static GenerationIntervalDto interval(String from, String to) {
        return new GenerationIntervalDto(from, to, fullMix());
    }

    private static Map<String, Object> intervalDto(String from, String to) {
        return Map.of("from", from, "to", to, "intensity", Map.of("forecast", 100, "actual", 90),
                "generationmix", fullMix());
    }

    private static String regionResponse(int regionId, String shortName, List<Map<String, Object>> intervals) {
        return json(Map.of("data", List.of(Map.of("regionid", regionId, "dnoregion", "DNO",
                "shortname", shortName, "data", intervals))));
    }

    private static String generationResponse(GenerationIntervalDto... intervals) {
        return json(Map.of("data", List.of(intervals)));
    }

    private static List<GenerationMixDto> fullMix() {
        return List.of(
                new GenerationMixDto("gas", 43.6),
                new GenerationMixDto("coal", 0.7),
                new GenerationMixDto("biomass", 4.2),
                new GenerationMixDto("nuclear", 17.6),
                new GenerationMixDto("hydro", 1.1),
                new GenerationMixDto("imports", 6.5),
                new GenerationMixDto("other", 0.3),
                new GenerationMixDto("wind", 6.8),
                new GenerationMixDto("solar", 18.1)
        );
    }

    private static ArrayNode mixNode(ObjectMapper mapper) {
        return mixNode(mapper, fullMix());
    }

    private static ArrayNode mixNode(ObjectMapper mapper, List<GenerationMixDto> mix) {
        ArrayNode values = mapper.createArrayNode();
        for (GenerationMixDto item : mix) {
            ObjectNode value = mapper.createObjectNode();
            value.put("fuel", item.fuel());
            value.put("perc", item.perc());
            values.add(value);
        }
        return values;
    }

    private static List<GenerationMixDto> roundedAllCleanMix() {
        return List.of(
                new GenerationMixDto("biomass", 0.0),
                new GenerationMixDto("coal", 0.0),
                new GenerationMixDto("imports", 0.0),
                new GenerationMixDto("gas", 0.0),
                new GenerationMixDto("nuclear", 0.0),
                new GenerationMixDto("other", 0.0),
                new GenerationMixDto("hydro", 0.0),
                new GenerationMixDto("solar", 0.1),
                new GenerationMixDto("wind", 100.0)
        );
    }

    private static String json(Object value) {
        try {
            return new ObjectMapper().writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new AssertionError(exception);
        }
    }
}
