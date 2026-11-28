package com.codibly.cleanchargebackend.identity.infrastructure.web;

import com.codibly.cleanchargebackend.shared.security.SpaCookieCsrfTokenRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.DefaultCsrfToken;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionCookiePolicyTest {

    @Test
    void productionSessionAndXsrfCookiesAreSecure() {
        SessionCookiePolicy production = new SessionCookiePolicy(true);
        assertTrue(production.sessionCookie("opaque-token", 120).toString().contains("Secure"));

        SpaCookieCsrfTokenRepository csrfRepository = new SpaCookieCsrfTokenRepository(
                CookieCsrfTokenRepository.withHttpOnlyFalse(), production);
        MockHttpServletResponse response = new MockHttpServletResponse();
        csrfRepository.saveToken(new DefaultCsrfToken("X-XSRF-TOKEN", "_csrf", "csrf-token"),
                new MockHttpServletRequest(), response);
        assertTrue(response.getHeader("Set-Cookie").contains("Secure"));
        assertTrue(response.getHeader("Set-Cookie").contains("SameSite=Lax"));
        assertTrue(!response.getHeader("Set-Cookie").contains("HttpOnly"));
    }
}
