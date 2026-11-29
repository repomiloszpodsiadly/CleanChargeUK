package com.codibly.cleanchargebackend.shared.api;

import com.codibly.cleanchargebackend.energy.api.controller.EnergyMixController;
import com.codibly.cleanchargebackend.energy.application.EnergyMixService;
import com.codibly.cleanchargebackend.energy.domain.*;
import com.codibly.cleanchargebackend.geography.api.controller.RegionCatalogController;
import com.codibly.cleanchargebackend.identity.application.SessionService;
import com.codibly.cleanchargebackend.identity.application.SessionTokenCodec;
import com.codibly.cleanchargebackend.identity.application.IdentityUnavailableException;
import com.codibly.cleanchargebackend.identity.application.SessionRateLimitExceededException;
import com.codibly.cleanchargebackend.identity.api.controller.SessionController;
import com.codibly.cleanchargebackend.planner.api.controller.ChargingWindowController;
import com.codibly.cleanchargebackend.planner.application.OptimalChargingWindowService;
import com.codibly.cleanchargebackend.planner.domain.ForecastCoverage;
import com.codibly.cleanchargebackend.planner.domain.OptimalChargingWindow;
import com.codibly.cleanchargebackend.planner.domain.WindowStatus;
import com.codibly.cleanchargebackend.shared.config.SecurityConfig;
import com.codibly.cleanchargebackend.shared.exception.DependencyUnavailableException;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {EnergyMixController.class, ChargingWindowController.class,
        RegionCatalogController.class, SessionController.class})
@AutoConfigureMockMvc
@Import({SecurityConfig.class, ApiProblemFactory.class, ApiExceptionHandler.class})
class ApiSecurityAndErrorsTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    EnergyMixService energyMixService;

    @MockitoBean
    OptimalChargingWindowService optimalChargingWindowService;

    @MockitoBean
    SessionService sessionService;

    @Test
    void canonicalReadRoutesArePublic() throws Exception {
        Instant asOf = Instant.parse("2025-01-01T00:00:00Z");
        var unavailable = List.of(
                new DailyEnergyMixSummary(java.time.LocalDate.parse("2025-01-01"), 48, 0, 0,
                        EnergyDataStatus.UNAVAILABLE, Map.of(), null),
                new DailyEnergyMixSummary(java.time.LocalDate.parse("2025-01-02"), 48, 0, 0,
                        EnergyDataStatus.UNAVAILABLE, Map.of(), null),
                new DailyEnergyMixSummary(java.time.LocalDate.parse("2025-01-03"), 48, 0, 0,
                        EnergyDataStatus.UNAVAILABLE, Map.of(), null));
        when(energyMixService.getDailyMix(null)).thenReturn(new EnergyDailySnapshot(
                EnergyDataSource.CARBON_INTENSITY_API, asOf, null,
                new CurrentEnergyMixSummary(asOf, EnergyDataStatus.UNAVAILABLE, Map.of(), null), unavailable));

        mockMvc.perform(get("/api/v1/energy/daily"))
                .andExpect(status().isOk())
                .andExpect(header().exists(RequestCorrelationFilter.TRACE_ID_HEADER));
        mockMvc.perform(get("/api/v1/energy/regions")).andExpect(status().isOk());
        when(optimalChargingWindowService.findOptimalWindow(eq(1), org.mockito.ArgumentMatchers.<Integer>isNull()))
                .thenReturn(new OptimalChargingWindow(null, "NATIONAL", asOf, 1,
                        WindowStatus.NO_WINDOW, null, null, null, ForecastCoverage.of(96, 0)));
        mockMvc.perform(get("/api/v1/planner/optimal-window").param("hours", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hours").value(1))
                .andExpect(jsonPath("$.coverageStatus").value("UNAVAILABLE"));
    }

    @Test
    void regionCatalogIsPublicAndContainsOnlyProviderDnoRegions() throws Exception {
        mockMvc.perform(get("/api/v1/energy/regions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", org.hamcrest.Matchers.hasSize(14)))
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].name").value("North Scotland"))
                .andExpect(jsonPath("$[4].id").value(5))
                .andExpect(jsonPath("$[4].name").value("Yorkshire"))
                .andExpect(jsonPath("$[5].name").value("North Wales"))
                .andExpect(jsonPath("$[12].id").value(13))
                .andExpect(jsonPath("$[12].name").value("London"))
                .andExpect(jsonPath("$[13].id").value(14))
                .andExpect(jsonPath("$[13].name").value("South East England"));
    }

    @Test
    void undefinedRoutesAndWriteOperationsAreDenied() throws Exception {
        mockMvc.perform(get("/api/v1/internal"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.errorCode").doesNotExist());

        mockMvc.perform(get("/api/v1/energy-mix")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/energy-mix")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/optimal-charging-window").param("hours", "1"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/optimal-charging-window").param("hours", "1"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/regions/13/summary")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/regions/13/summary")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/energy/daily/extra")).andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/health/anything")).andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/energy/daily"))
                .andExpect(status().isForbidden());
    }

    @Test
    void csrfRejectionIsCorrelatedAndUsesProblemDetails() throws Exception {
        var result = mockMvc.perform(post("/api/v1/energy/daily").header("Origin", "http://localhost:3000"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();

        String traceId = result.getResponse().getHeader(RequestCorrelationFilter.TRACE_ID_HEADER);
        org.assertj.core.api.Assertions.assertThat(traceId).matches("[A-Za-z0-9-]{8,64}");
        org.assertj.core.api.Assertions.assertThat(result.getResponse().getContentAsString())
                .contains("\"traceId\":\"" + traceId + "\"");
    }

    @Test
    void stateChangingRequestsRequireOneExactAllowedOrigin() throws Exception {
        for (String origin : new String[]{null, "null", "http://localhost:3000.attacker.test", "https://localhost:3000"}) {
            var request = post("/api/v1/session");
            if (origin != null) {
                request.header("Origin", origin);
            }
            mockMvc.perform(request)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ORIGIN_FORBIDDEN"));
        }

        mockMvc.perform(post("/api/v1/session").header("Origin", "http://localhost:3000"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));

        mockMvc.perform(post("/api/v1/session")
                        .header("Origin", "http://localhost:3000", "http://localhost:3000")
                        .header("X-Forwarded-Host", "localhost:3000"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORIGIN_FORBIDDEN"));
    }

    @Test
    void reservationIdentityIsCookieBackedAndPersistenceFailuresReturnSanitized503() throws Exception {
        String token = "A".repeat(43);
        when(sessionService.findActive(token)).thenReturn(java.util.Optional.empty());
        mockMvc.perform(get("/api/v1/reservations").cookie(new Cookie("CCUK_SESSION", token)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"))
                .andExpect(header().string("Cache-Control", "no-store"));

        when(sessionService.findActive(token)).thenThrow(new IdentityUnavailableException(
                new IllegalStateException("private database detail")));
        var failure = mockMvc.perform(get("/api/v1/reservations")
                        .cookie(new Cookie("CCUK_SESSION", token))
                        .header("X-Owner-Id", UUID.randomUUID().toString()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value("Booking services are temporarily unavailable. Please try again later."))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        org.assertj.core.api.Assertions.assertThat(failure.getResponse().getContentAsString())
                .doesNotContain("private database detail")
                .doesNotContain(SessionTokenCodec.sha256Hex(token));
    }

    @Test
    void sessionCreationRateLimitUses429ProblemDetails() throws Exception {
        var csrf = mockMvc.perform(get("/api/v1/session/csrf")).andReturn().getResponse().getCookie("XSRF-TOKEN");
        org.assertj.core.api.Assertions.assertThat(csrf).isNotNull();
        when(sessionService.bootstrap(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new SessionRateLimitExceededException());

        mockMvc.perform(post("/api/v1/session")
                        .cookie(csrf)
                        .header("X-XSRF-TOKEN", csrf.getValue())
                        .header("Origin", "http://localhost:3000"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("SESSION_RATE_LIMITED"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void validTraceIdIsPreservedAndInvalidTraceIdIsReplaced() throws Exception {
        mockMvc.perform(get("/api/v1/internal").header(RequestCorrelationFilter.TRACE_ID_HEADER, "client-trace-1234"))
                .andExpect(status().isForbidden())
                .andExpect(header().string(RequestCorrelationFilter.TRACE_ID_HEADER, "client-trace-1234"))
                .andExpect(jsonPath("$.traceId").value("client-trace-1234"));

        mockMvc.perform(get("/api/v1/internal").header(RequestCorrelationFilter.TRACE_ID_HEADER, "invalid trace"))
                .andExpect(status().isForbidden())
                .andExpect(header().exists(RequestCorrelationFilter.TRACE_ID_HEADER))
                .andExpect(jsonPath("$.traceId").value(org.hamcrest.Matchers.not("invalid trace")));
    }

    @Test
    void healthProbePathsAreExplicitAndHealthDoesNotExposeDetails() throws Exception {
        for (String path : List.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")) {
            var result = mockMvc.perform(get(path)).andReturn();
            org.assertj.core.api.Assertions.assertThat(result.getResponse().getStatus()).isNotEqualTo(403);
            org.assertj.core.api.Assertions.assertThat(result.getResponse().getContentAsString())
                    .doesNotContain("\"components\"")
                    .doesNotContain("\"details\"");
        }
    }

    @Test
    void explicitInvalidRequestGetsBadRequest() throws Exception {
        when(optimalChargingWindowService.findOptimalWindow(eq(0), org.mockito.ArgumentMatchers.<Integer>isNull()))
                .thenThrow(new com.codibly.cleanchargebackend.shared.exception.InvalidRequestException("hours outside range"));
        mockMvc.perform(get("/api/v1/planner/optimal-window").param("hours", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void unexpectedArgumentErrorsStayServerErrors() throws Exception {
        when(optimalChargingWindowService.findOptimalWindow(eq(1), org.mockito.ArgumentMatchers.<Integer>isNull()))
                .thenThrow(new IllegalArgumentException("unexpected internal invariant failure"));
        mockMvc.perform(get("/api/v1/planner/optimal-window").param("hours", "1"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("The request could not be completed."));
    }

    @Test
    void invalidRequestHasProblemDetailsAndCorrelatedTraceId() throws Exception {
        var result = mockMvc.perform(get("/api/v1/planner/optimal-window").param("hours", "not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:cleancharge:problem:invalid_request"))
                .andExpect(jsonPath("$.title").value("Invalid request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").exists())
                .andExpect(jsonPath("$.instance").value("/api/v1/planner/optimal-window"))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.errorCode").doesNotExist())
                .andExpect(header().exists(RequestCorrelationFilter.TRACE_ID_HEADER))
                .andReturn();

        String traceId = result.getResponse().getHeader(RequestCorrelationFilter.TRACE_ID_HEADER);
        org.assertj.core.api.Assertions.assertThat(traceId).matches("[A-Za-z0-9-]{8,64}");
        org.assertj.core.api.Assertions.assertThat(result.getResponse().getContentAsString())
                .contains("\"traceId\":\"" + traceId + "\"");
    }

    @Test
    void unavailableEnergyProviderReturnsSanitized503Problem() throws Exception {
        when(optimalChargingWindowService.findOptimalWindow(eq(1), org.mockito.ArgumentMatchers.<Integer>isNull()))
                .thenThrow(new DependencyUnavailableException("private upstream message with credentials"));

        mockMvc.perform(get("/api/v1/planner/optimal-window").param("hours", "1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value("Energy data is temporarily unavailable. Please try again later."))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("credentials"))));
    }
}
