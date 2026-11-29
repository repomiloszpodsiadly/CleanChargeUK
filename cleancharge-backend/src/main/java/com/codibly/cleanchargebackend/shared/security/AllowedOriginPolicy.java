package com.codibly.cleanchargebackend.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.net.URI;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Exact scheme/host/port allowlist. It never trusts Host or forwarded headers. */
public class AllowedOriginPolicy {

    private final Set<String> allowedOrigins;

    public AllowedOriginPolicy(Environment environment) {
        String configuredOrigins;
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            configuredOrigins = environment.getProperty("app.public-origin", "");
        } else {
            configuredOrigins = environment.getProperty("app.allowed-write-origins",
                    "http://localhost:3000,http://127.0.0.1:3000,http://localhost:4200,http://127.0.0.1:4200");
        }
        this.allowedOrigins = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(value -> canonicalOrigin(value, true))
                .collect(Collectors.toUnmodifiableSet());
        if (this.allowedOrigins.isEmpty()) {
            throw new IllegalArgumentException("At least one allowed write origin must be configured");
        }
    }

    public boolean allows(HttpServletRequest request) {
        Enumeration<String> values = request.getHeaders("Origin");
        if (values == null || !values.hasMoreElements()) {
            return false;
        }
        String origin = values.nextElement();
        return !values.hasMoreElements() && allows(origin);
    }

    public boolean allows(String origin) {
        try {
            return allowedOrigins.contains(canonicalOrigin(origin, false));
        } catch (IllegalArgumentException invalidOrigin) {
            return false;
        }
    }

    private static String canonicalOrigin(String value, boolean allowTrailingSlash) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || "null".equals(value)) {
            throw new IllegalArgumentException("Invalid origin");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid origin", exception);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getPath();
        if (!(scheme.equals("http") || scheme.equals("https")) || host.isEmpty() || uri.getUserInfo() != null
                || (path != null && !path.isEmpty() && !(allowTrailingSlash && "/".equals(path)))
                || uri.getQuery() != null || uri.getFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65_535) {
            throw new IllegalArgumentException("Invalid origin");
        }
        int port = uri.getPort();
        if ((scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443)) {
            port = -1;
        }
        return scheme + "://" + host + (port < 0 ? "" : ":" + port);
    }
}
