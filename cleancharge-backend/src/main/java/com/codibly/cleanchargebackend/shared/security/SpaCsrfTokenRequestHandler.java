package com.codibly.cleanchargebackend.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.util.StringUtils;

import java.util.Enumeration;
import java.util.function.Supplier;

/** Uses masked request attributes for BREACH protection and accepts Angular's raw cookie token header. */
public class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private final CsrfTokenRequestHandler xorHandler = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       Supplier<CsrfToken> deferredCsrfToken) {
        xorHandler.handle(request, response, deferredCsrfToken);
        if ("/api/v1/session/csrf".equals(request.getRequestURI())) {
            deferredCsrfToken.get();
        }
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        Enumeration<String> values = request.getHeaders(csrfToken.getHeaderName());
        if (values == null || !values.hasMoreElements()) return null;
        String headerValue = values.nextElement();
        if (values.hasMoreElements() || !StringUtils.hasText(headerValue)) return null;
        return headerValue;
    }
}
