package com.codibly.cleanchargebackend.identity.infrastructure.web;

import com.codibly.cleanchargebackend.shared.security.SpaCookieCsrfTokenRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import jakarta.servlet.http.Cookie;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.DefaultCsrfToken;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SessionCookiePolicyTest {

    @Test
    void productionSessionAndXsrfCookiesAreSecure() {
        SessionCookiePolicy production = new SessionCookiePolicy(true);
        String sessionCookie = production.sessionCookie("opaque-token", 120).toString();
        assertTrue(sessionCookie.startsWith("__Host-CCUK_SESSION="));
        assertTrue(sessionCookie.contains("Secure"));
        assertTrue(sessionCookie.contains("Path=/"));
        assertFalse(sessionCookie.contains("Domain="));
        assertEquals("__Host-XSRF-TOKEN", production.csrfCookieName());

        SpaCookieCsrfTokenRepository csrfRepository = new SpaCookieCsrfTokenRepository(
                CookieCsrfTokenRepository.withHttpOnlyFalse(), production, production.csrfCookieName());
        MockHttpServletResponse response = new MockHttpServletResponse();
        csrfRepository.saveToken(new DefaultCsrfToken("X-XSRF-TOKEN", "_csrf", "csrf-token"),
                new MockHttpServletRequest(), response);
        assertTrue(response.getHeader("Set-Cookie").contains("Secure"));
        assertTrue(response.getHeader("Set-Cookie").startsWith("__Host-XSRF-TOKEN="));
        assertTrue(response.getHeader("Set-Cookie").contains("Path=/"));
        assertFalse(response.getHeader("Set-Cookie").contains("Domain="));
        assertTrue(response.getHeader("Set-Cookie").contains("SameSite=Lax"));
        assertTrue(!response.getHeader("Set-Cookie").contains("HttpOnly"));
    }

    @Test
    void localHttpKeepsTheReadableCookieNamesWithoutSecure() {
        SessionCookiePolicy local = new SessionCookiePolicy(false);
        assertEquals("CCUK_SESSION", local.sessionCookieName());
        assertEquals("XSRF-TOKEN", local.csrfCookieName());
        assertFalse(local.sessionCookie("opaque-token", 120).toString().contains("Secure"));
    }

    @Test
    void productionReaderAcceptsOnlyThePrefixedSessionCookieAndRejectsDuplicates() {
        String token = "a".repeat(43);
        SessionCookieReader productionReader = new SessionCookieReader("__Host-CCUK_SESSION");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("CCUK_SESSION", token));
        assertTrue(productionReader.read(request).isEmpty());

        request.setCookies(new Cookie("__Host-CCUK_SESSION", token));
        assertEquals(token, productionReader.read(request).orElseThrow());
        request.setCookies(new Cookie("__Host-CCUK_SESSION", token), new Cookie("__Host-CCUK_SESSION", token));
        assertThrows(AmbiguousSessionCookieException.class, () -> productionReader.read(request));
    }
}
