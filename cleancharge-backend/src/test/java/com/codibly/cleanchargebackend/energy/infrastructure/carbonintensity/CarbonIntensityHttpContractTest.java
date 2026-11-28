package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.domain.DailyEnergyMixCalculator;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataStatus;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.planner.domain.ChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindowCalculator;
import com.codibly.cleanchargebackend.planner.domain.WindowStatus;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class CarbonIntensityHttpContractTest {

    private static final String NATIONAL_URL = "http://carbon/generation/{from}/{to}";
    private static final String REGIONAL_URL = "http://carbon/regional/intensity/{from}/{to}/regionid/{regionid}";
    private static final String NATIONAL_INTENSITY_URL = "http://carbon/intensity/{from}/{to}";

    @Test
    void deserializesTheNationalDocumentedJsonThroughRestTemplate() throws IOException {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(request -> {
                    assertThat(request.getMethod()).isEqualTo(HttpMethod.GET);
                    assertThat(request.getURI().getPath()).isEqualTo("/generation/2018-01-20T12:00Z/2018-01-20T12:30Z");
                })
                .andRespond(withSuccess(fixture("carbon-intensity/national-generation-doc-example.json"),
                        MediaType.APPLICATION_JSON));

        CarbonIntensityEnergyDataAdapter adapter = adapter(restTemplate);
        List<GenerationSlot> slots = adapter.getNationalGeneration(
                Instant.parse("2018-01-20T12:00:00Z"), Instant.parse("2018-01-20T12:30:00Z"));

        assertThat(slots).hasSize(1);
        assertThat(slots.getFirst().fuelShare()).hasSize(9).containsEntry(FuelType.GAS, 43.6);
        server.verify();
    }

    @Test
    void deserializesTheDocumentedRegionalArrayAndSelectsByNumericId() throws IOException {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(request -> {
                    assertThat(request.getMethod()).isEqualTo(HttpMethod.GET);
                    assertThat(request.getURI().getPath()).isEqualTo(
                            "/regional/intensity/2018-01-20T12:00Z/2018-01-20T12:30Z/regionid/3");
                })
                .andRespond(withSuccess(fixture("carbon-intensity/regional-id-doc-example-array.json"),
                        MediaType.APPLICATION_JSON));

        CarbonIntensityEnergyDataAdapter adapter = adapter(restTemplate);
        List<GenerationSlot> slots = adapter.getCiRegionGeneration(3,
                Instant.parse("2018-01-20T12:00:00Z"), Instant.parse("2018-01-20T12:30:00Z"));

        assertThat(slots).hasSize(1);
        assertThat(slots.getFirst().fuelShare()).hasSize(9).containsEntry(FuelType.GAS, 43.6);
        server.verify();
    }

    @Test
    void deserializesTheRecordedRegionSixObjectAndAllowsItsUpstreamDisplayName() throws IOException {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(request -> {
                    assertThat(request.getMethod()).isEqualTo(HttpMethod.GET);
                    assertThat(request.getURI().getPath()).isEqualTo(
                            "/regional/intensity/2026-11-25T10:00Z/2026-11-25T11:30Z/regionid/6");
                })
                .andRespond(withSuccess(fixture("carbon-intensity/regional-id-6-live-response.json"),
                        MediaType.APPLICATION_JSON));

        CarbonIntensityEnergyDataAdapter adapter = adapter(restTemplate);
        List<GenerationSlot> slots = adapter.getCiRegionGeneration(6,
                Instant.parse("2026-11-25T10:00:00Z"), Instant.parse("2026-11-25T11:30:00Z"));

        assertThat(CiRegion.fromId(6).getShortName()).isEqualTo("North Wales");
        assertThat(slots).hasSize(3);
        assertThat(slots).extracting(GenerationSlot::from).containsExactly(
                java.time.OffsetDateTime.parse("2026-11-25T10:00:00Z"),
                java.time.OffsetDateTime.parse("2026-11-25T10:30:00Z"),
                java.time.OffsetDateTime.parse("2026-11-25T11:00:00Z"));
        assertThat(slots.getFirst().fuelShare()).hasSize(9).containsEntry(FuelType.GAS, 34.3);
        server.verify();
    }

    @Test
    void deserializesRecordedNationalIntensityAndKeepsForecastAndActualSeparate() throws IOException {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(request -> {
                    assertThat(request.getMethod()).isEqualTo(HttpMethod.GET);
                    assertThat(request.getURI().getPath()).isEqualTo("/intensity/2026-11-26T20:30Z/2026-11-26T21:00Z");
                })
                .andRespond(withSuccess(fixture("carbon-intensity/national-intensity-live-response.json"),
                        MediaType.APPLICATION_JSON));

        var slots = adapter(restTemplate).getNationalCarbonIntensity(
                Instant.parse("2026-11-26T20:30:00Z"), Instant.parse("2026-11-26T21:00:00Z"));

        assertThat(slots).hasSize(1);
        assertThat(slots.getFirst().forecast()).isEqualByComparingTo("150");
        assertThat(slots.getFirst().actual()).isEqualByComparingTo("176");
        server.verify();
    }

    @Test
    void deserializesRegionalIntensityFromTheObservedSingleRegionObjectEnvelope() throws IOException {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(request -> {
                    assertThat(request.getMethod()).isEqualTo(HttpMethod.GET);
                    assertThat(request.getURI().getPath()).isEqualTo(
                            "/regional/intensity/2026-11-25T10:00Z/2026-11-25T11:30Z/regionid/6");
                })
                .andRespond(withSuccess(fixture("carbon-intensity/regional-id-6-live-response.json"),
                        MediaType.APPLICATION_JSON));

        var slots = adapter(restTemplate).getCiRegionCarbonIntensity(6,
                Instant.parse("2026-11-25T10:00:00Z"), Instant.parse("2026-11-25T11:30:00Z"));

        assertThat(slots).hasSize(3);
        assertThat(slots.getFirst().forecast()).isEqualByComparingTo("135");
        assertThat(slots).extracting(slot -> slot.from()).containsExactly(
                Instant.parse("2026-11-25T10:00:00Z"),
                Instant.parse("2026-11-25T10:30:00Z"),
                Instant.parse("2026-11-25T11:00:00Z"));
        server.verify();
    }

    @Test
    void isolatesARealMalformedJsonIntervalAndPreservesHonestCoverageAndPlannerGaps() throws IOException {
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode fixture = objectMapper.readTree(fixture("carbon-intensity/national-generation-doc-example.json"));
        ObjectNode intervalTemplate = (ObjectNode) fixture.path("data").get(0);

        ObjectNode first = intervalTemplate.deepCopy();
        first.put("from", "2018-01-20T12:00Z");
        first.put("to", "2018-01-20T12:30Z");
        ObjectNode malformed = intervalTemplate.deepCopy();
        malformed.put("from", "2018-01-20T12:30Z");
        malformed.put("to", "2018-01-20T13:00Z");
        ((ObjectNode) malformed.path("generationmix").get(0)).put("perc", "not-a-number");
        ObjectNode ambiguousValidDuplicate = intervalTemplate.deepCopy();
        ambiguousValidDuplicate.put("from", "2018-01-20T12:30Z");
        ambiguousValidDuplicate.put("to", "2018-01-20T13:00Z");
        ObjectNode last = intervalTemplate.deepCopy();
        last.put("from", "2018-01-20T13:00Z");
        last.put("to", "2018-01-20T13:30Z");

        ArrayNode intervals = objectMapper.createArrayNode().add(first).add(malformed)
                .add(ambiguousValidDuplicate).add(last);
        ObjectNode responseBody = objectMapper.createObjectNode().set("data", intervals);

        ObjectNode regionalBody = (ObjectNode) objectMapper.readTree(
                fixture("carbon-intensity/regional-id-6-live-response.json"));
        ArrayNode regionalIntervals = (ArrayNode) regionalBody.path("data").path("data");
        ((ObjectNode) regionalIntervals.get(2).path("generationmix").get(0)).put("perc", "not-a-number");

        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(request -> {
                    assertThat(request.getMethod()).isEqualTo(HttpMethod.GET);
                    assertThat(request.getURI().getPath()).isEqualTo(
                            "/generation/2018-01-20T12:00Z/2018-01-20T13:30Z");
                })
                .andRespond(withSuccess(objectMapper.writeValueAsString(responseBody), MediaType.APPLICATION_JSON));
        server.expect(request -> {
                    assertThat(request.getMethod()).isEqualTo(HttpMethod.GET);
                    assertThat(request.getURI().getPath()).contains(
                            "/regional/intensity/2026-11-25T10:00Z/2026-11-25T11:30Z/regionid/6");
                })
                .andRespond(withSuccess(objectMapper.writeValueAsString(regionalBody), MediaType.APPLICATION_JSON));

        var adapter = adapter(restTemplate);
        List<GenerationSlot> slots = adapter.getNationalGeneration(
                Instant.parse("2018-01-20T12:00:00Z"), Instant.parse("2018-01-20T13:30:00Z"));

        assertThat(slots).hasSize(2).extracting(GenerationSlot::from).containsExactly(
                java.time.OffsetDateTime.parse("2018-01-20T12:00:00Z"),
                java.time.OffsetDateTime.parse("2018-01-20T13:00:00Z"));
        var day = DailyEnergyMixCalculator.calculateDays(slots, LocalDate.of(2018, 1, 20),
                java.time.ZoneId.of("Europe/London")).getFirst();
        assertThat(day.status()).isEqualTo(EnergyDataStatus.PARTIAL);
        assertThat(day.validSlots()).isEqualTo(2);
        assertThat(day.coveragePercentage()).isEqualTo(2 * 100.0 / 48);
        ChargingWindow window = OptimalChargingWindowCalculator.calculate(1, slots,
                Instant.parse("2018-01-20T12:00:00Z"));
        assertThat(window.status()).isEqualTo(WindowStatus.NO_WINDOW);

        List<GenerationSlot> regionalSlots = adapter.getCiRegionGeneration(6,
                Instant.parse("2026-11-25T10:00:00Z"), Instant.parse("2026-11-25T11:30:00Z"));
        assertThat(regionalSlots).hasSize(2).extracting(GenerationSlot::from).containsExactly(
                java.time.OffsetDateTime.parse("2026-11-25T10:00:00Z"),
                java.time.OffsetDateTime.parse("2026-11-25T11:00:00Z"));
        var regionalDay = DailyEnergyMixCalculator.calculateDays(regionalSlots, LocalDate.of(2026, 11, 25),
                java.time.ZoneId.of("Europe/London")).getFirst();
        assertThat(regionalDay.status()).isEqualTo(EnergyDataStatus.PARTIAL);
        assertThat(regionalDay.validSlots()).isEqualTo(2);
        assertThat(OptimalChargingWindowCalculator.calculate(1, regionalSlots,
                Instant.parse("2026-11-25T10:00:00Z")).status()).isEqualTo(WindowStatus.NO_WINDOW);
        server.verify();
    }

    @Test
    void rejectsWrongAndDuplicateRegionalIdentitiesOverHttp() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(request -> assertThat(request.getURI().getPath()).contains("/regionid/6"))
                .andRespond(withSuccess("{\"data\":{\"regionid\":2,\"data\":[]}}", MediaType.APPLICATION_JSON));
        server.expect(request -> assertThat(request.getURI().getPath()).contains("/regionid/6"))
                .andRespond(withSuccess("{\"data\":[{\"regionid\":6,\"data\":[]},{\"regionid\":6,\"data\":[]}]}",
                        MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter(restTemplate).getCiRegionGeneration(6,
                Instant.parse("2025-01-01T10:00:00Z"), Instant.parse("2025-01-01T11:00:00Z")))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("different region");
        assertThatThrownBy(() -> adapter(restTemplate).getCiRegionGeneration(6,
                Instant.parse("2025-01-01T10:00:00Z"), Instant.parse("2025-01-01T11:00:00Z")))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("duplicate");
        server.verify();
    }

    @Test
    void rejectsNullFuelPercentagesThroughTheRealAdapterAtTheHttpBoundary() throws IOException {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        String fixture = fixture("carbon-intensity/national-generation-doc-example.json")
                .replace("\"fuel\": \"gas\", \"perc\": 43.6", "\"fuel\": \"gas\", \"perc\": null");
        server.expect(request -> assertThat(request.getMethod()).isEqualTo(HttpMethod.GET))
                .andRespond(withSuccess(fixture, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter(restTemplate).getNationalGeneration(
                Instant.parse("2018-01-20T12:00:00Z"), Instant.parse("2018-01-20T12:30:00Z")))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessage("Carbon Intensity returned no valid generation intervals");
        server.verify();
    }

    @Test
    void distinguishesAnEmptyIntervalListFromAProviderFailure() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(request -> assertThat(request.getMethod()).isEqualTo(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":{\"regionid\":6,\"dnoregion\":\"SP Manweb\",\"shortname\":\"North Wales & Merseyside\",\"data\":[]}}",
                        MediaType.APPLICATION_JSON));

        List<GenerationSlot> slots = adapter(restTemplate).getCiRegionGeneration(6,
                Instant.parse("2025-01-01T10:00:00Z"), Instant.parse("2025-01-01T11:00:00Z"));

        assertThat(slots).isEmpty();
        server.verify();
    }

    @Test
    void treatsMalformedProviderJsonAsUnavailable() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(request -> assertThat(request.getMethod()).isEqualTo(HttpMethod.GET))
                .andRespond(withSuccess("{malformed", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter(restTemplate).getCiRegionGeneration(6,
                Instant.parse("2025-01-01T10:00:00Z"), Instant.parse("2025-01-01T11:00:00Z")))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessage("Carbon Intensity service is unavailable");
        server.verify();
    }

    private static CarbonIntensityEnergyDataAdapter adapter(RestTemplate restTemplate) {
        return new CarbonIntensityEnergyDataAdapter(restTemplate, new ObjectMapper(),
                new CarbonApiProperties(URI.create("http://carbon"), Duration.ofSeconds(2), Duration.ofSeconds(5)));
    }

    private static String fixture(String path) throws IOException {
        try (InputStream stream = new ClassPathResource(path).getInputStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
