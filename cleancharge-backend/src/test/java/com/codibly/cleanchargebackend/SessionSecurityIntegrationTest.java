package com.codibly.cleanchargebackend;

import com.codibly.cleanchargebackend.identity.application.SessionTokenCodec;
import com.codibly.cleanchargebackend.identity.application.SessionCreationRateLimiter;
import com.codibly.cleanchargebackend.identity.application.SessionService;
import com.codibly.cleanchargebackend.identity.infrastructure.persistence.DemoUserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import com.codibly.cleanchargebackend.shared.security.SpaCookieCsrfTokenRepository;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class SessionSecurityIntegrationTest {

    private static final String ALLOWED_ORIGIN = "http://localhost:3000";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DemoUserRepository demoUserRepository;

    @Autowired
    private SessionCreationRateLimiter rateLimiter;

    @Autowired
    private Clock businessClock;

    @Autowired
    private SpaCookieCsrfTokenRepository csrfTokenRepository;

    @Test
    void csrfRepositoryUsesTheExplicitReadableLaxCookiePolicy() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        csrfTokenRepository.saveToken(new DefaultCsrfToken("X-XSRF-TOKEN", "_csrf", "test-token"),
                new MockHttpServletRequest(), response);

        assertTrue(response.getHeader("Set-Cookie").contains("SameSite=Lax"), response.getHeader("Set-Cookie"));
        assertTrue(!response.getHeader("Set-Cookie").contains("HttpOnly"));
    }

    @Test
    void csrfBootstrapExchangesAngularCookieAndSessionCreationStoresOnlyTheHash() throws Exception {
        Cookie csrfCookie = csrfCookie();
        String csrfSetCookie = lastResponseSetCookie;

        MvcResult bootstrap = postSession(csrfCookie, null)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.expiresAt").isNotEmpty())
                .andReturn();

        Cookie sessionCookie = bootstrap.getResponse().getCookie("CCUK_SESSION");
        assertNotNull(sessionCookie);
        String sessionSetCookie = bootstrap.getResponse().getHeader("Set-Cookie");
        assertNotNull(sessionSetCookie);
        assertTrue(sessionSetCookie.contains("Path=/"));
        assertTrue(sessionSetCookie.contains("HttpOnly"));
        assertTrue(sessionSetCookie.contains("SameSite=Lax"));
        assertTrue(sessionSetCookie.contains("Max-Age=2592000"));
        assertTrue(!sessionSetCookie.contains("Secure"));
        assertTrue(!sessionSetCookie.contains("Domain="));
        assertTrue(csrfSetCookie.contains("XSRF-TOKEN="));
        assertTrue(!csrfSetCookie.contains("HttpOnly"));
        assertTrue(csrfSetCookie.contains("SameSite=Lax"), csrfSetCookie);
        assertTrue(!csrfSetCookie.contains("Secure"));

        String rawToken = sessionCookie.getValue();
        String tokenHash = SessionTokenCodec.sha256Hex(rawToken);
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.demo_users WHERE session_token_hash = ?
                """, Integer.class, tokenHash));
        assertTrue(bootstrap.getResponse().getContentAsString().contains("expiresAt"));
        assertTrue(!bootstrap.getResponse().getContentAsString().contains(rawToken));
        assertTrue(!bootstrap.getResponse().getContentAsString().contains(tokenHash));
    }

    @Test
    void sessionBootstrapIsIdempotentAndSeparateCookieJarsGetIndependentOwners() throws Exception {
        Cookie csrfA = csrfCookie();
        Cookie sessionA = postSession(csrfA, null).andReturn().getResponse().getCookie("CCUK_SESSION");
        Cookie csrfB = csrfCookie();
        Cookie sessionB = postSession(csrfB, null).andReturn().getResponse().getCookie("CCUK_SESSION");
        assertNotNull(sessionA);
        assertNotNull(sessionB);
        assertNotEquals(sessionA.getValue(), sessionB.getValue());

        Cookie reusedA = postSession(csrfA, sessionA).andReturn().getResponse().getCookie("CCUK_SESSION");
        assertNotNull(reusedA);
        assertEquals(sessionA.getValue(), reusedA.getValue());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.demo_users WHERE session_token_hash = ?
                """, Integer.class, SessionTokenCodec.sha256Hex(sessionA.getValue())));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.demo_users WHERE session_token_hash = ?
                """, Integer.class, SessionTokenCodec.sha256Hex(sessionB.getValue())));

        SessionService freshService = new SessionService(demoUserRepository, rateLimiter, businessClock);
        assertTrue(freshService.findActive(sessionA.getValue()).isPresent());
        MvcResult privateHistory = mockMvc.perform(get("/api/v1/reservations").cookie(sessionA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        assertNull(privateHistory.getRequest().getSession(false), "private authentication must not create a servlet session");
        mockMvc.perform(get("/api/v1/reservations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
    }

    @Test
    void authenticatedHistoryDoesNotClearCsrfCookieNeededForTheNextWrite() throws Exception {
        Cookie csrf = csrfCookie();
        Cookie session = postSession(csrf, null).andReturn().getResponse().getCookie("CCUK_SESSION");
        assertNotNull(session);

        MvcResult history = mockMvc.perform(get("/api/v1/reservations").cookie(csrf, session))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();

        assertTrue(history.getResponse().getHeaders("Set-Cookie").stream()
                        .noneMatch(cookie -> cookie.startsWith("XSRF-TOKEN=")
                                && cookie.matches("(?i).*;\\s*max-age=0(?:;.*)?")),
                "an authenticated read must not expire the browser's CSRF cookie");
        mockMvc.perform(post("/api/v1/session").header("Origin", ALLOWED_ORIGIN)
                        .cookie(csrf, session).header("X-XSRF-TOKEN", csrf.getValue()))
                .andExpect(status().isOk());
    }

    @Test
    void missingInvalidAndExpiredSessionsCannotReadPrivateRoutesAndExpiredBootstrapCreatesANewOwner() throws Exception {
        mockMvc.perform(get("/api/v1/reservations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"))
                .andExpect(header().string("Cache-Control", "no-store"));
        mockMvc.perform(get("/api/v1/reservations").header("X-Owner-Id", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));
        mockMvc.perform(get("/api/v1/reservations").cookie(new Cookie("CCUK_SESSION", "malformed")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));

        String expiredToken = SessionTokenCodec.newToken(new SecureRandom());
        String expiredHash = SessionTokenCodec.sha256Hex(expiredToken);
        Instant expiredAt = Instant.now().minusSeconds(60);
        jdbc.update("""
                INSERT INTO cleancharge.demo_users (id, session_token_hash, created_at, expires_at)
                VALUES (?, ?, ?, ?)
                """, UUID.randomUUID(), expiredHash, offset(expiredAt.minusSeconds(86_400)), offset(expiredAt));

        mockMvc.perform(get("/api/v1/reservations").cookie(new Cookie("CCUK_SESSION", expiredToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"));

        Cookie csrf = csrfCookie();
        mockMvc.perform(delete("/api/v1/reservations/" + UUID.randomUUID())
                        .header("Origin", ALLOWED_ORIGIN)
                        .header("X-XSRF-TOKEN", csrf.getValue())
                        .cookie(new Cookie("CCUK_SESSION", expiredToken), csrf))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REQUIRED"))
                .andExpect(header().string("Cache-Control", "no-store"));
        MvcResult reinitialized = postSession(csrf, new Cookie("CCUK_SESSION", expiredToken))
                .andExpect(status().isOk())
                .andReturn();
        Cookie newSession = reinitialized.getResponse().getCookie("CCUK_SESSION");
        assertNotNull(newSession);
        assertNotEquals(expiredToken, newSession.getValue());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.demo_users WHERE session_token_hash = ?
                """, Integer.class, expiredHash));
    }

    @Test
    void bootstrapRequiresTheRealCsrfHeaderAndRejectsDuplicateIdentityCookies() throws Exception {
        mockMvc.perform(post("/api/v1/session").header("Origin", ALLOWED_ORIGIN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));

        Cookie csrf = csrfCookie();
        mockMvc.perform(post("/api/v1/session")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(csrf)
                        .param("_csrf", csrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));

        mockMvc.perform(post("/api/v1/session")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(csrf)
                        .header("X-XSRF-TOKEN", csrf.getValue(), csrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));

        mockMvc.perform(post("/api/v1/session")
                        .cookie(csrf)
                        .header("X-XSRF-TOKEN", csrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORIGIN_FORBIDDEN"));

        mockMvc.perform(post("/api/v1/session")
                        .header("Origin", "https://attacker.example")
                        .cookie(csrf)
                        .header("X-XSRF-TOKEN", csrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ORIGIN_FORBIDDEN"));

        mockMvc.perform(post("/api/v1/session")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(csrf, new Cookie(csrf.getName(), csrf.getValue()))
                        .header("X-XSRF-TOKEN", csrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));

        mockMvc.perform(post("/api/v1/session")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(csrf)
                        .header("X-XSRF-TOKEN", "wrong-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));

        Cookie sessionA = postSession(csrf, null).andReturn().getResponse().getCookie("CCUK_SESSION");
        Cookie sessionB = postSession(csrfCookie(), null).andReturn().getResponse().getCookie("CCUK_SESSION");
        assertNotNull(sessionA);
        assertNotNull(sessionB);
        mockMvc.perform(post("/api/v1/session")
                        .header("Origin", ALLOWED_ORIGIN)
                        .cookie(csrf, sessionA, sessionB)
                        .header("X-XSRF-TOKEN", csrf.getValue()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    private String lastResponseSetCookie;

    private Cookie csrfCookie() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/session/csrf"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(cookie);
        lastResponseSetCookie = result.getResponse().getHeader("Set-Cookie");
        assertNotNull(lastResponseSetCookie);
        return cookie;
    }

    private org.springframework.test.web.servlet.ResultActions postSession(Cookie csrf, Cookie session) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/v1/session")
                .header("Origin", ALLOWED_ORIGIN)
                .cookie(csrf)
                .header("X-XSRF-TOKEN", csrf.getValue());
        if (session != null) {
            request.cookie(session);
        }
        return mockMvc.perform(request);
    }

    private static OffsetDateTime offset(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
