package com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity;

import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationApiResponse;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.GenerationMixDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.RegionIdApiResponse;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.RegionIdIntervalDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.RegionIdItemDto;
import com.codibly.cleanchargebackend.energy.infrastructure.carbonintensity.dto.RegionalIntensityDto;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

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
                .thenReturn(json(new GenerationApiResponse(List.of(second, before, first, first, after))));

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
                .thenReturn(json(new GenerationApiResponse(List.of())));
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
                .thenReturn(json(new GenerationApiResponse(null)));
        assertThatThrownBy(() -> adapter.getNationalGeneration(FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("incomplete national");
    }

    @Test
    void preservesAValidPartialResponseForCoverageCalculation() {
        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(json(new GenerationApiResponse(List.of(
                        interval("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z")
                ))));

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
                    return json(regionResponse(regionId, region.getShortName(), List.of(
                            intervalDto("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z")
                    )));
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
                .thenReturn(json(regionResponse(2, CiRegion.SOUTH_SCOTLAND.getShortName(), List.of())));
        assertThatThrownBy(() -> adapter.getCiRegionGeneration(1, FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("different region");

        when(restTemplate.getForObject(eq(REGIONAL_URL), eq(String.class), anyString(), anyString(), any()))
                .thenReturn(json(regionResponse(6, "North Wales & Merseyside", List.of(
                        intervalDto("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z")
                ))));
        assertThat(adapter.getCiRegionGeneration(6, FROM, TO)).hasSize(1);
    }

    @Test
    void rejectsDuplicateRegionEntriesInsteadOfSelectingByPosition() {
        RegionIdItemDto northWales = new RegionIdItemDto(6, "SP Manweb", "North Wales & Merseyside", List.of());
        when(restTemplate.getForObject(eq(REGIONAL_URL), eq(String.class), anyString(), anyString(), any()))
                .thenReturn(json(new RegionIdApiResponse(List.of(northWales, northWales))));

        assertThatThrownBy(() -> adapter.getCiRegionGeneration(6, FROM, TO))
                .isInstanceOf(DependencyUnavailableException.class)
                .hasMessageContaining("duplicate");
    }

    @Test
    void emptyRegionalIntervalListIsAValidEmptyResult() {
        when(restTemplate.getForObject(eq(REGIONAL_URL), eq(String.class), anyString(), anyString(), any()))
                .thenReturn(json(regionResponse(1, CiRegion.NORTH_SCOTLAND.getShortName(), List.of())));

        assertThat(adapter.getCiRegionGeneration(1, FROM, TO)).isEmpty();
    }

    @Test
    void invalidProviderIntervalIsAProviderFailureWhenNoValidIntervalRemains() {
        GenerationIntervalDto invalid = new GenerationIntervalDto(
                "2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z", List.of()
        );
        when(restTemplate.getForObject(eq(NATIONAL_URL), eq(String.class), anyString(), anyString()))
                .thenReturn(json(new GenerationApiResponse(List.of(invalid))));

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
                .thenReturn(json(new GenerationApiResponse(List.of(
                        interval("2025-01-01T10:00:00Z", "2025-01-01T10:30:00Z"), invalid
                ))));

        List<GenerationSlot> result = adapter.getNationalGeneration(FROM, TO);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().from()).isEqualTo(OffsetDateTime.parse("2025-01-01T10:00:00Z"));
    }

    private static GenerationIntervalDto interval(String from, String to) {
        return new GenerationIntervalDto(from, to, fullMix());
    }

    private static RegionIdIntervalDto intervalDto(String from, String to) {
        return new RegionIdIntervalDto(from, to, new RegionalIntensityDto(100, 90, "low"), fullMix());
    }

    private static RegionIdApiResponse regionResponse(int regionId, String shortName, List<RegionIdIntervalDto> intervals) {
        return new RegionIdApiResponse(List.of(new RegionIdItemDto(regionId, "DNO", shortName, intervals)));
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

    private static String json(Object value) {
        try {
            return new ObjectMapper().writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new AssertionError(exception);
        }
    }
}
