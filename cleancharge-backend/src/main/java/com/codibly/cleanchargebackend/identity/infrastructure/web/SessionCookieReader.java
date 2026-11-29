package com.codibly.cleanchargebackend.identity.infrastructure.web;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

import java.util.Optional;
import java.util.regex.Pattern;

public class SessionCookieReader {

    public static final String COOKIE_NAME = "CCUK_SESSION";
    private static final int MAX_COOKIE_VALUE_LENGTH = 128;
    private static final Pattern VALID_TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private final String cookieName;

    public SessionCookieReader() {
        this(COOKIE_NAME);
    }

    public SessionCookieReader(String cookieName) {
        this.cookieName = cookieName;
    }

    public Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }

        String value = null;
        int matches = 0;
        for (Cookie cookie : cookies) {
            if (cookieName.equals(cookie.getName())) {
                matches++;
                value = cookie.getValue();
            }
        }
        if (matches > 1) {
            throw new AmbiguousSessionCookieException();
        }
        if (matches == 0 || value == null || value.length() > MAX_COOKIE_VALUE_LENGTH
                || !VALID_TOKEN.matcher(value).matches()) {
            return Optional.empty();
        }
        return Optional.of(value);
    }
}
