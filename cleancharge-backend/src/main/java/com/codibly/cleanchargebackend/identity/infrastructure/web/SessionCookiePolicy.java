package com.codibly.cleanchargebackend.identity.infrastructure.web;

import org.springframework.http.ResponseCookie;

import java.time.Duration;

public class SessionCookiePolicy {

    private final boolean secure;

    public SessionCookiePolicy(boolean secure) {
        this.secure = secure;
    }

    public boolean secure() {
        return secure;
    }

    public String sessionCookieName() {
        return secure ? "__Host-CCUK_SESSION" : SessionCookieReader.COOKIE_NAME;
    }

    public String csrfCookieName() {
        return secure ? "__Host-XSRF-TOKEN" : "XSRF-TOKEN";
    }

    public ResponseCookie sessionCookie(String token, long maxAgeSeconds) {
        return ResponseCookie.from(sessionCookieName(), token)
                .httpOnly(true)
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .secure(secure)
                .build();
    }

}
