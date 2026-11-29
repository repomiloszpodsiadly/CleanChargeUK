package com.codibly.cleanchargebackend.shared.security;

import com.codibly.cleanchargebackend.identity.infrastructure.web.SessionCookiePolicy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Cookie;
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
    private final String cookieName;

    public SpaCookieCsrfTokenRepository(CookieCsrfTokenRepository tokenRepository, SessionCookiePolicy cookiePolicy) {
        this(tokenRepository, cookiePolicy, COOKIE_NAME);
    }

    public SpaCookieCsrfTokenRepository(CookieCsrfTokenRepository tokenRepository, SessionCookiePolicy cookiePolicy,
                                        String cookieName) {
        this.tokenRepository = tokenRepository;
        this.cookiePolicy = cookiePolicy;
        this.cookieName = cookieName;
    }

    @Override
    public CsrfToken generateToken(HttpServletRequest request) {
        return tokenRepository.generateToken(request);
    }

    @Override
    public void saveToken(CsrfToken token, HttpServletRequest request, HttpServletResponse response) {
        String value = token == null ? "" : token.getToken();
        ResponseCookie.ResponseCookieBuilder cookie = ResponseCookie.from(cookieName, value)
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
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            int matches = 0;
            for (Cookie cookie : cookies) {
                if (cookieName.equals(cookie.getName())) matches++;
            }
            if (matches > 1) return null;
        }
        return tokenRepository.loadToken(request);
    }
}
