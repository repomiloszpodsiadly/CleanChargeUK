package com.codibly.cleanchargebackend.planner.api.controller;

import com.codibly.cleanchargebackend.planner.application.OptimalChargingWindowService;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.ForecastCoverage;
import com.codibly.cleanchargebackend.planner.domain.WindowStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ChargingWindowController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({com.codibly.cleanchargebackend.shared.api.ApiExceptionHandler.class,
        com.codibly.cleanchargebackend.shared.api.ApiProblemFactory.class})
class ChargingWindowControllerTest {

    @Autowired MockMvc mockMvc;
    @MockitoBean OptimalChargingWindowService service;

    @Test
    void canonicalRouteDefaultsToNationalAndReturnsTypedNoWindow() throws Exception {
        Instant now = Instant.parse("2025-01-01T00:00:00Z");
        when(service.findOptimalWindow(6, (Integer) null)).thenReturn(new OptimalChargingWindow(
                null, "NATIONAL", now, 6, WindowStatus.NO_WINDOW, null, null, null,
                ForecastCoverage.of(96, 0)));

        mockMvc.perform(get("/api/v1/planner/optimal-window").param("hours", "6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("carbon-intensity-api"))
                .andExpect(jsonPath("$.region").value("NATIONAL"))
                .andExpect(jsonPath("$.regionId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.hours").value(6))
                .andExpect(jsonPath("$.status").value("NO_WINDOW"))
                .andExpect(jsonPath("$.start").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.averageCleanEnergyPercentage").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.expectedSlots").value(96))
                .andExpect(jsonPath("$.validSlots").value(0))
                .andExpect(jsonPath("$.coveragePercentage").value(0.0))
                .andExpect(jsonPath("$.coverageStatus").value("UNAVAILABLE"));

        verify(service).findOptimalWindow(6, (Integer) null);
    }

    @Test
    void passesSelectedRegionIdToService() throws Exception {
        Instant now = Instant.parse("2025-01-01T00:00:00Z");
        when(service.findOptimalWindow(eq(2), eq(13))).thenReturn(new OptimalChargingWindow(
                13, "London", now, 2, WindowStatus.AVAILABLE, now, now.plusSeconds(7200), 55.5,
                ForecastCoverage.of(96, 96)));

        mockMvc.perform(get("/api/v1/planner/optimal-window").param("hours", "2").param("regionId", "13"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.regionId").value(13))
                .andExpect(jsonPath("$.region").value("London"))
                .andExpect(jsonPath("$.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.averageCleanEnergyPercentage").value(55.5))
                .andExpect(jsonPath("$.coverageStatus").value("COMPLETE"))
                .andExpect(jsonPath("$.validSlots").value(96));

        verify(service).findOptimalWindow(2, 13);
    }
}
