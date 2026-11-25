package com.codibly.cleanchargebackend.energy.api.controller;

import com.codibly.cleanchargebackend.energy.application.EnergyMixService;
import com.codibly.cleanchargebackend.energy.domain.*;
import com.codibly.cleanchargebackend.shared.api.dto.FuelShareDto;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(EnergyMixController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({com.codibly.cleanchargebackend.shared.api.ApiExceptionHandler.class,
        com.codibly.cleanchargebackend.shared.api.ApiProblemFactory.class})
class EnergyMixControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean EnergyMixService energyMixService;

    @Test
    void canonicalDailyRoutePassesOptionalRegionAndReturnsCoverageContract() throws Exception {
        Instant now = Instant.parse("2025-01-01T12:00:00Z");
        var days = List.of(
                new DailyEnergyMixSummary(LocalDate.parse("2025-01-01"), 48, 1, 100.0 / 48,
                        EnergyDataStatus.PARTIAL, Map.of(FuelType.WIND, 0.0), 0.0),
                new DailyEnergyMixSummary(LocalDate.parse("2025-01-02"), 48, 0, 0,
                        EnergyDataStatus.UNAVAILABLE, Map.of(), null),
                new DailyEnergyMixSummary(LocalDate.parse("2025-01-03"), 48, 0, 0,
                        EnergyDataStatus.UNAVAILABLE, Map.of(), null));
        when(energyMixService.getDailyMix(13)).thenReturn(new EnergyDailySnapshot(
                EnergyDataSource.CARBON_INTENSITY_API, now, 13,
                new CurrentEnergyMixSummary(now, EnergyDataStatus.UNAVAILABLE, Map.of(), null), days));

        mockMvc.perform(get("/api/v1/energy/daily").param("regionId", "13"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("carbon-intensity-api"))
                .andExpect(jsonPath("$.regionId").value(13))
                .andExpect(jsonPath("$.currentStatus").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.currentCleanEnergyPercentage").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.days.length()").value(3))
                .andExpect(jsonPath("$.days[0].expectedSlots").value(48))
                .andExpect(jsonPath("$.days[0].validSlots").value(1))
                .andExpect(jsonPath("$.days[0].status").value("PARTIAL"))
                .andExpect(jsonPath("$.days[0].mix[?(@.fuel=='wind')].percentage").value(0.0))
                .andExpect(jsonPath("$.days[1].cleanEnergyPercentage").value(org.hamcrest.Matchers.nullValue()));

        verify(energyMixService).getDailyMix(13);
    }
}
