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

    public ResponseCookie sessionCookie(String token, long maxAgeSeconds) {
        return ResponseCookie.from(SessionCookieReader.COOKIE_NAME, token)
                .httpOnly(true)
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .secure(secure)
                .build();
    }

}
