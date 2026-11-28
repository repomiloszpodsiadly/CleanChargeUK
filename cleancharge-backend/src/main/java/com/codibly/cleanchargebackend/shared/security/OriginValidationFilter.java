package com.codibly.cleanchargebackend.shared.security;

import com.codibly.cleanchargebackend.shared.api.ApiProblemFactory;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

public class OriginValidationFilter extends OncePerRequestFilter {

    private final AllowedOriginPolicy originPolicy;
    private final ApiProblemFactory problemFactory;
    private final ObjectMapper objectMapper;

    public OriginValidationFilter(AllowedOriginPolicy originPolicy, ApiProblemFactory problemFactory,
                                  ObjectMapper objectMapper) {
        this.originPolicy = originPolicy;
        this.problemFactory = problemFactory;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (isStateChanging(request.getMethod()) && !originPolicy.allows(request)) {
            problemFactory.write(HttpStatus.FORBIDDEN, "Origin rejected",
                    "This request origin is not allowed.", "ORIGIN_FORBIDDEN", request, response, objectMapper);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static boolean isStateChanging(String method) {
        return !("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)
                || "OPTIONS".equalsIgnoreCase(method) || "TRACE".equalsIgnoreCase(method));
    }
}
