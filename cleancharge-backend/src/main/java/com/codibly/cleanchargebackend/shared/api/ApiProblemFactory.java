package com.codibly.cleanchargebackend.shared.api;

import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;

@Component
public class ApiProblemFactory {

    public ProblemDetail create(
            HttpStatus status,
            String title,
            String detail,
            String errorCode,
            HttpServletRequest request
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("urn:cleancharge:problem:" + errorCode.toLowerCase(Locale.ROOT)));
        problem.setTitle(title);
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("errorCode", errorCode);

        Object traceId = request.getAttribute(RequestCorrelationFilter.TRACE_ID_ATTRIBUTE);
        if (traceId instanceof String value) {
            problem.setProperty("traceId", value);
        }
        return problem;
    }

    public void write(
            HttpStatus status,
            String title,
            String detail,
            String errorCode,
            HttpServletRequest request,
            HttpServletResponse response,
            ObjectMapper objectMapper
    ) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), create(status, title, detail, errorCode, request));
    }
}
