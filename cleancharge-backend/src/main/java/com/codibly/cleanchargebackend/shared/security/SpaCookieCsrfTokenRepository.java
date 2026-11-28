package com.codibly.cleanchargebackend.shared.security;

import com.codibly.cleanchargebackend.identity.infrastructure.web.SessionCookiePolicy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;

import java.time.Duration;

/** Keeps Spring's cookie token codec while setting browser cookie attributes explicitly. */
public class SpaCookieCsrfTokenRepository implements CsrfTokenRepository {

    public static final String COOKIE_NAME = "XSRF-TOKEN";
    private final CookieCsrfTokenRepository tokenRepository;
    private final SessionCookiePolicy cookiePolicy;

    public SpaCookieCsrfTokenRepository(CookieCsrfTokenRepository tokenRepository, SessionCookiePolicy cookiePolicy) {
        this.tokenRepository = tokenRepository;
        this.cookiePolicy = cookiePolicy;
    }

    @Override
    public CsrfToken generateToken(HttpServletRequest request) {
        return tokenRepository.generateToken(request);
    }

    @Override
    public void saveToken(CsrfToken token, HttpServletRequest request, HttpServletResponse response) {
        String value = token == null ? "" : token.getToken();
        ResponseCookie.ResponseCookieBuilder cookie = ResponseCookie.from(COOKIE_NAME, value)
                .path("/")
                .httpOnly(false)
                .sameSite("Lax")
                .secure(cookiePolicy.secure());
        if (token == null) {
            cookie.maxAge(Duration.ZERO);
        }
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.build().toString());
    }

    @Override
    public CsrfToken loadToken(HttpServletRequest request) {
        return tokenRepository.loadToken(request);
    }
}
