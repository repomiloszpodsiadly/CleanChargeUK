package com.codibly.cleanchargebackend.shared.security;

import com.codibly.cleanchargebackend.identity.application.DemoUserPrincipal;
import com.codibly.cleanchargebackend.identity.application.IdentityUnavailableException;
import com.codibly.cleanchargebackend.identity.application.SessionService;
import com.codibly.cleanchargebackend.identity.infrastructure.persistence.DemoUserEntity;
import com.codibly.cleanchargebackend.identity.infrastructure.web.AmbiguousSessionCookieException;
import com.codibly.cleanchargebackend.identity.infrastructure.web.SessionCookieReader;
import com.codibly.cleanchargebackend.shared.api.ApiProblemFactory;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;

public class IdentityAuthenticationFilter extends OncePerRequestFilter {

    private static final String RESERVATION_PATH = "/api/v1/reservations";
    private final SessionService sessionService;
    private final SessionCookieReader cookieReader;
    private final ApiProblemFactory problemFactory;
    private final ObjectMapper objectMapper;

    public IdentityAuthenticationFilter(SessionService sessionService, SessionCookieReader cookieReader,
                                        ApiProblemFactory problemFactory, ObjectMapper objectMapper) {
        this.sessionService = sessionService;
        this.cookieReader = cookieReader;
        this.problemFactory = problemFactory;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !(RESERVATION_PATH.equals(path) || path.startsWith(RESERVATION_PATH + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        try {
            var token = cookieReader.read(request);
            if (token.isEmpty()) {
                sessionRequired(request, response);
                return;
            }
            var user = sessionService.findActive(token.get());
            if (user.isEmpty()) {
                sessionRequired(request, response);
                return;
            }
            authenticate(user.get());
            filterChain.doFilter(request, response);
        } catch (AmbiguousSessionCookieException invalidCookie) {
            sessionRequired(request, response);
        } catch (IdentityUnavailableException unavailable) {
            problemFactory.write(HttpStatus.SERVICE_UNAVAILABLE, "Booking temporarily unavailable",
                    "Booking services are temporarily unavailable. Please try again later.",
                    "DEPENDENCY_UNAVAILABLE", request, response, objectMapper);
        }
    }

    private void authenticate(DemoUserEntity user) {
        DemoUserPrincipal principal = new DemoUserPrincipal(user.getId(), user.getExpiresAt());
        var authentication = new UsernamePasswordAuthenticationToken(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_BOOKING_USER")));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
    }

    private void sessionRequired(HttpServletRequest request, HttpServletResponse response) throws IOException {
        problemFactory.write(HttpStatus.UNAUTHORIZED, "Booking session required",
                "A valid booking session is required.", "SESSION_REQUIRED", request, response, objectMapper);
    }
}
