package com.codibly.cleanchargebackend.shared.api;

import com.codibly.cleanchargebackend.energy.api.controller.EnergyMixController;
import com.codibly.cleanchargebackend.energy.application.EnergyMixService;
import com.codibly.cleanchargebackend.energy.domain.RegionScope;
import com.codibly.cleanchargebackend.planner.api.controller.ChargingWindowController;
import com.codibly.cleanchargebackend.planner.application.OptimalChargingWindowService;
import com.codibly.cleanchargebackend.shared.config.SecurityConfig;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {EnergyMixController.class, ChargingWindowController.class})
@AutoConfigureMockMvc
@Import({SecurityConfig.class, ApiProblemFactory.class, ApiExceptionHandler.class})
class ApiSecurityAndErrorsTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    EnergyMixService energyMixService;

    @MockitoBean
    OptimalChargingWindowService optimalChargingWindowService;

    @Test
    void versionedAndLegacyReadRoutesArePublic() throws Exception {
        when(energyMixService.getThreeDayMix()).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/energy-mix"))
                .andExpect(status().isOk())
                .andExpect(header().exists(RequestCorrelationFilter.TRACE_ID_HEADER));
        mockMvc.perform(get("/api/energy-mix")).andExpect(status().isOk());
    }

    @Test
    void undefinedRoutesAndWriteOperationsAreDenied() throws Exception {
        mockMvc.perform(get("/api/v1/internal"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mockMvc.perform(post("/api/v1/energy-mix"))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidRequestHasProblemDetailsAndCorrelatedTraceId() throws Exception {
        mockMvc.perform(get("/api/v1/optimal-charging-window").param("hours", "not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:cleancharge:problem:invalid_request"))
                .andExpect(jsonPath("$.title").value("Invalid request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").exists())
                .andExpect(jsonPath("$.instance").value("/api/v1/optimal-charging-window"))
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(header().exists(RequestCorrelationFilter.TRACE_ID_HEADER));
    }

    @Test
    void unavailableEnergyProviderReturnsSanitized503Problem() throws Exception {
        when(optimalChargingWindowService.findOptimalWindow(eq(1), eq(RegionScope.NATIONAL)))
                .thenThrow(new DependencyUnavailableException("private upstream message with credentials"));

        mockMvc.perform(get("/api/v1/optimal-charging-window").param("hours", "1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("DEPENDENCY_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value("Energy data is temporarily unavailable. Please try again later."))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("credentials"))));
    }
}
