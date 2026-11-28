package com.codibly.cleanchargebackend.energy.api.controller;

import com.codibly.cleanchargebackend.energy.application.EnergyForecastService;
import com.codibly.cleanchargebackend.energy.domain.CarbonIntensitySlot;
import com.codibly.cleanchargebackend.energy.domain.EnergyDataSource;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshot;
import com.codibly.cleanchargebackend.energy.domain.EnergyForecastSnapshotFactory;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.energy.domain.GenerationSlot;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import com.codibly.cleanchargebackend.identity.application.SessionService;
import com.codibly.cleanchargebackend.shared.api.ApiExceptionHandler;
import com.codibly.cleanchargebackend.shared.api.ApiProblemFactory;
import com.codibly.cleanchargebackend.shared.config.SecurityConfig;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import com.codibly.cleanchargebackend.shared.exception.InvalidRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(EnergyForecastController.class)
@AutoConfigureMockMvc
@Import({SecurityConfig.class, ApiProblemFactory.class, ApiExceptionHandler.class})
class EnergyForecastControllerTest {

    private static final Instant AS_OF = Instant.parse("2025-01-01T12:00:00Z");

    @Autowired MockMvc mockMvc;
    @MockitoBean EnergyForecastService forecasts;
    @MockitoBean Clock clock;
    @MockitoBean SessionService sessionService;

    @Test
    void forecastHasSharedUtcAxisExplicitGapsRealZeroAndIndependentMetricCoverage() throws Exception {
        when(clock.instant()).thenReturn(AS_OF);
        when(forecasts.loadThreeLondonDays(13, AS_OF)).thenReturn(snapshot(13, AS_OF, 3, false));

        mockMvc.perform(get("/api/v1/energy/forecast").param("regionId", "13"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.regionId").value(13))
                .andExpect(jsonPath("$.intervalMinutes").value(30))
                .andExpect(jsonPath("$.slots.length()").value(96))
                .andExpect(jsonPath("$.generation.expectedSlots").value(96))
                .andExpect(jsonPath("$.generation.validSlots").value(2))
                .andExpect(jsonPath("$.generation.status").value("PARTIAL"))
                .andExpect(jsonPath("$.intensity.validSlots").value(2))
                .andExpect(jsonPath("$.slots[0].cleanEnergyPercentage").value(60.0))
                .andExpect(jsonPath("$.slots[0].carbonIntensity.forecast").value(0))
                .andExpect(jsonPath("$.slots[0].carbonIntensity.actual").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.slots[1].cleanEnergyPercentage").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.slots[1].carbonIntensity").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.slots[2].carbonIntensity.actual").value(0))
                .andExpect(jsonPath("$.slots[2].carbonIntensity.forecast").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.slots[0].carbonIntensity.unit").value("gCO2/kWh"));
        verify(forecasts).loadThreeLondonDays(13, AS_OF);
    }

    @Test
    void nonAlignedForecastUsesOnlyCompleteHalfHoursInsideTheRollingHorizon() throws Exception {
        Instant nonAligned = AS_OF.plusSeconds(7 * 60);
        when(clock.instant()).thenReturn(nonAligned);
        when(forecasts.loadThreeLondonDays(null, nonAligned)).thenReturn(snapshot(null, nonAligned, 0, true));

        mockMvc.perform(get("/api/v1/energy/forecast"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2025-01-01T12:30:00Z"))
                .andExpect(jsonPath("$.to").value("2025-01-03T12:00:00Z"))
                .andExpect(jsonPath("$.generation.expectedSlots").value(95))
                .andExpect(jsonPath("$.slots.length()").value(95));
    }

    @Test
    void regionalBatchReturnsAllFourteenRegionsOnOneCommonAxisBelowProxyLimit() throws Exception {
        when(clock.instant()).thenReturn(AS_OF);
        Map<Integer, EnergyForecastSnapshot> snapshots = new LinkedHashMap<>();
        for (CiRegion region : CiRegion.dnoRegions()) {
            snapshots.put(region.getId(), completeSnapshot(region.getId(), AS_OF, false));
        }
        when(forecasts.loadRegionalForecastBatch(AS_OF)).thenReturn(snapshots);

        MvcResult result = mockMvc.perform(get("/api/v1/energy/regions/forecast"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalMinutes").value(30))
                .andExpect(jsonPath("$.timeline.length()").value(96))
                .andExpect(jsonPath("$.regions.length()").value(14))
                .andExpect(jsonPath("$.regions[0].regionId").value(1))
                .andExpect(jsonPath("$.regions[13].regionId").value(14))
                .andExpect(jsonPath("$.regions[13].slots.length()").value(96))
                .andExpect(jsonPath("$.regions[13].generation.validSlots").value(96))
                .andExpect(jsonPath("$.regions[13].slots[0].cleanEnergyPercentage").value(60.0))
                .andReturn();

        assertThat(result.getResponse().getContentAsByteArray()).hasSizeLessThan(512 * 1024);
    }

    @Test
    void regionalBatchKeepsUnavailableRegionsAndDoesNotTurnMissingValuesIntoZero() throws Exception {
        when(clock.instant()).thenReturn(AS_OF);
        Map<Integer, EnergyForecastSnapshot> snapshots = new LinkedHashMap<>();
        for (CiRegion region : CiRegion.dnoRegions()) {
            snapshots.put(region.getId(), completeSnapshot(region.getId(), AS_OF, region.getId() == 14));
        }
        when(forecasts.loadRegionalForecastBatch(AS_OF)).thenReturn(snapshots);

        mockMvc.perform(get("/api/v1/energy/regions/forecast"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.regions.length()").value(14))
                .andExpect(jsonPath("$.regions[13].generation.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.regions[13].slots.length()").value(96))
                .andExpect(jsonPath("$.regions[13].slots[0].cleanEnergyPercentage")
                        .value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.regions[13].slots[0].carbonIntensity")
                        .value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void rejectsMalformedDuplicateAndUnsupportedForecastParameters() throws Exception {
        when(clock.instant()).thenReturn(AS_OF);
        when(forecasts.loadThreeLondonDays(17, AS_OF))
                .thenThrow(new InvalidRequestException("regionId must identify a supported DNO region"));

        mockMvc.perform(get("/api/v1/energy/forecast").param("regionId", "17"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(get("/api/v1/energy/forecast").param("regionId", "13", "14"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(get("/api/v1/energy/forecast").param("from", AS_OF.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(get("/api/v1/energy/regions/forecast").param("regionId", "13"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void mapsUnavailableProviderToSanitizedProblemAndKeepsUnlistedGetDenied() throws Exception {
        when(clock.instant()).thenReturn(AS_OF);
        when(forecasts.loadThreeLondonDays(null, AS_OF))
                .thenThrow(new DependencyUnavailableException("private upstream payload secret"));

        mockMvc.perform(get("/api/v1/energy/forecast"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("secret"))));
        mockMvc.perform(get("/api/v1/energy/forecast/internal"))
                .andExpect(status().isForbidden());
    }

    private static EnergyForecastSnapshot snapshot(Integer regionId, Instant asOf, int validSlots, boolean empty) {
        LocalDate date = asOf.atZone(ZoneId.of("Europe/London")).toLocalDate();
        Instant snapshotFrom = date.atStartOfDay(ZoneId.of("Europe/London")).toInstant();
        Instant snapshotTo = date.plusDays(3).atStartOfDay(ZoneId.of("Europe/London")).toInstant();
        Instant firstTimelineSlot = asOf;
        List<GenerationSlot> generation = new ArrayList<>();
        List<CarbonIntensitySlot> intensity = new ArrayList<>();
        if (!empty) {
            for (int index = 0; index < validSlots; index++) {
                Instant from = firstTimelineSlot.plusSeconds((long) index * 1800);
                if (index != 1) generation.add(generation(from));
                if (index == 0) intensity.add(new CarbonIntensitySlot(from, from.plusSeconds(1800), BigDecimal.ZERO, null));
                if (index == 2) intensity.add(new CarbonIntensitySlot(from, from.plusSeconds(1800), null, BigDecimal.ZERO));
            }
        }
        return EnergyForecastSnapshotFactory.create(regionId, EnergyDataSource.CARBON_INTENSITY_API,
                snapshotFrom, snapshotTo, asOf, asOf, generation, asOf, intensity);
    }

    private static EnergyForecastSnapshot completeSnapshot(Integer regionId, Instant asOf, boolean empty) {
        LocalDate date = asOf.atZone(ZoneId.of("Europe/London")).toLocalDate();
        Instant snapshotFrom = date.atStartOfDay(ZoneId.of("Europe/London")).toInstant();
        Instant snapshotTo = date.plusDays(3).atStartOfDay(ZoneId.of("Europe/London")).toInstant();
        List<GenerationSlot> generation = new ArrayList<>();
        List<CarbonIntensitySlot> intensity = new ArrayList<>();
        if (!empty) {
            for (int index = 0; index < 96; index++) {
                Instant from = asOf.plusSeconds((long) index * 1800);
                generation.add(generation(from));
                intensity.add(new CarbonIntensitySlot(from, from.plusSeconds(1800),
                        BigDecimal.valueOf(100 + index), index % 2 == 0 ? BigDecimal.valueOf(110 + index) : null));
            }
        }
        return EnergyForecastSnapshotFactory.create(regionId, EnergyDataSource.CARBON_INTENSITY_API,
                snapshotFrom, snapshotTo, asOf, asOf, generation, asOf, intensity);
    }

    private static GenerationSlot generation(Instant from) {
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        for (FuelType fuel : FuelType.values()) mix.put(fuel, 0.0);
        mix.put(FuelType.WIND, 60.0);
        mix.put(FuelType.GAS, 40.0);
        return new GenerationSlot(from.atOffset(ZoneOffset.UTC), from.plusSeconds(1800).atOffset(ZoneOffset.UTC), mix);
    }
}
