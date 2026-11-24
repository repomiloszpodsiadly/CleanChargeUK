package com.codibly.cleanchargebackend.energy.api.controller;

import com.codibly.cleanchargebackend.energy.application.RegionDashboardService;
import com.codibly.cleanchargebackend.energy.application.model.RegionChargingWindow;
import com.codibly.cleanchargebackend.energy.application.model.RegionDailyMix;
import com.codibly.cleanchargebackend.energy.application.model.RegionDashboardSummary;
import com.codibly.cleanchargebackend.energy.domain.FuelType;
import com.codibly.cleanchargebackend.geography.domain.CiRegion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RegionDashboardController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({com.codibly.cleanchargebackend.shared.api.ApiExceptionHandler.class, com.codibly.cleanchargebackend.shared.api.ApiProblemFactory.class})
class RegionDashboardControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    RegionDashboardService regionDashboardService;

    @Test
    @DisplayName("GET /api/regions/{regionId}/summary: maps the application result to the response contract")
    void getRegionSummary_returnsDto() throws Exception {
        int regionId = CiRegion.LONDON.getId();
        Map<FuelType, Double> currentMix = shares("wind", 60.0, "gas", 40.0);
        Map<FuelType, Double> dailyMix = shares("wind", 70.0, "gas", 30.0);
        RegionDashboardSummary summary = new RegionDashboardSummary(
                CiRegion.LONDON,
                currentMix,
                List.of(new RegionChargingWindow(
                        2,
                        OffsetDateTime.parse("2025-01-01T10:00:00Z"),
                        OffsetDateTime.parse("2025-01-01T12:00:00Z"),
                        55.5
                )),
                List.of(new RegionDailyMix(LocalDate.parse("2025-01-01"), 70.0, dailyMix))
        );
        when(regionDashboardService.getRegionSummary(regionId)).thenReturn(summary);

        mockMvc.perform(get("/api/regions/{regionId}/summary", regionId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.regionId").value(regionId))
                .andExpect(jsonPath("$.name").value("London"))
                .andExpect(jsonPath("$.currentMix.length()").value(2))
                .andExpect(jsonPath("$.currentMix[?(@.fuel=='wind')].percentage").exists())
                .andExpect(jsonPath("$.currentMix[?(@.fuel=='gas')].percentage").exists())
                .andExpect(jsonPath("$.chargingWindows.length()").value(1))
                .andExpect(jsonPath("$.chargingWindows[0].hours").value(2))
                .andExpect(jsonPath("$.chargingWindows[0].start").exists())
                .andExpect(jsonPath("$.chargingWindows[0].end").exists())
                .andExpect(jsonPath("$.chargingWindows[0].averageCleanEnergyPercentage").value(55.5))
                .andExpect(jsonPath("$.dailyMixes.length()").value(1))
                .andExpect(jsonPath("$.dailyMixes[0].date").value("2025-01-01"))
                .andExpect(jsonPath("$.dailyMixes[0].cleanPercentage").value(70.0))
                .andExpect(jsonPath("$.dailyMixes[0].mix").isArray());

        verify(regionDashboardService).getRegionSummary(regionId);
        verifyNoMoreInteractions(regionDashboardService);
    }

    private static Map<FuelType, Double> shares(Object... values) {
        Map<FuelType, Double> mix = new EnumMap<>(FuelType.class);
        for (int i = 0; i < values.length; i += 2) {
            mix.put(FuelType.fromApi((String) values[i]), (Double) values[i + 1]);
        }
        return mix;
    }
}
