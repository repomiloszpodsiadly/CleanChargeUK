package com.codibly.cleanchargebackend.shared.api;

import jakarta.servlet.ServletException;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestCorrelationFilterTest {

    private final RequestCorrelationFilter filter = new RequestCorrelationFilter();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void replacesInvalidTraceIdAndClearsMdcWhenChainFails() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestCorrelationFilter.TRACE_ID_HEADER, "trace id with spaces");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> traceIdSeenByChain = new AtomicReference<>();

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            traceIdSeenByChain.set(MDC.get("traceId"));
            throw new ServletException("downstream failure");
        })).isInstanceOf(ServletException.class).hasMessage("downstream failure");

        String traceId = response.getHeader(RequestCorrelationFilter.TRACE_ID_HEADER);
        assertThat(traceId).matches("[A-Za-z0-9-]{8,64}").isNotEqualTo("trace id with spaces");
        assertThat(request.getAttribute(RequestCorrelationFilter.TRACE_ID_ATTRIBUTE)).isEqualTo(traceId);
        assertThat(traceIdSeenByChain.get()).isEqualTo(traceId);
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void nestedErrorDispatchKeepsOneTraceIdAndDoesNotRunFilterLogicTwice() throws IOException, ServletException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> originalTraceId = new AtomicReference<>();
        AtomicReference<String> nestedTraceId = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> {
            originalTraceId.set((String) req.getAttribute(RequestCorrelationFilter.TRACE_ID_ATTRIBUTE));
            ((MockHttpServletRequest) req).setDispatcherType(DispatcherType.ERROR);
            filter.doFilter(req, res, (nestedRequest, nestedResponse) -> {
                nestedTraceId.set((String) nestedRequest.getAttribute(RequestCorrelationFilter.TRACE_ID_ATTRIBUTE));
                assertThat(MDC.get("traceId")).isEqualTo(originalTraceId.get());
            });
        });

        assertThat(nestedTraceId.get()).isEqualTo(originalTraceId.get());
        assertThat(response.getHeader(RequestCorrelationFilter.TRACE_ID_HEADER)).isEqualTo(originalTraceId.get());
        assertThat(MDC.get("traceId")).isNull();
    }
}
