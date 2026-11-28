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
import java.util.regex.Pattern;

@Component
public class ApiProblemFactory {

    private static final Pattern CONTROL_CHARACTERS = Pattern.compile("[\\u0000-\\u001f\\u007f]");

    public ProblemDetail create(
            HttpStatus status,
            String title,
            String detail,
            String code,
            HttpServletRequest request
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("urn:cleancharge:problem:" + code.toLowerCase(Locale.ROOT)));
        problem.setTitle(title);
        problem.setInstance(safeInstance(request));
        problem.setProperty("code", code);
        problem.setProperty("traceId", RequestCorrelationFilter.traceIdFor(request));
        return problem;
    }

    private URI safeInstance(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null || !path.startsWith("/") || path.startsWith("//")
                || path.contains("\\") || CONTROL_CHARACTERS.matcher(path).find()) {
            return URI.create("/api");
        }
        try {
            URI instance = URI.create(path);
            if (instance.isAbsolute() || instance.getRawAuthority() != null
                    || instance.getRawQuery() != null || instance.getRawFragment() != null) {
                return URI.create("/api");
            }
            return instance;
        } catch (IllegalArgumentException ignored) {
            return URI.create("/api");
        }
    }

    public void write(
            HttpStatus status,
            String title,
            String detail,
            String code,
            HttpServletRequest request,
            HttpServletResponse response,
            ObjectMapper objectMapper
    ) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        ProblemDetail problem = create(status, title, detail, code, request);
        response.setHeader(RequestCorrelationFilter.TRACE_ID_HEADER,
                (String) problem.getProperties().get("traceId"));
        objectMapper.writeValue(response.getOutputStream(), problem);
    }
}
