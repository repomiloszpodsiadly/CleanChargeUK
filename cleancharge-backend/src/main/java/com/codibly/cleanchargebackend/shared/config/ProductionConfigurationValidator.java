package com.codibly.cleanchargebackend.shared.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Fails startup when the production-only deployment inputs are unsafe or incomplete. */
@Component
@Profile("prod")
public class ProductionConfigurationValidator {

    private static final String CANONICAL_CARBON_API = "https://api.carbonintensity.org.uk";

    public ProductionConfigurationValidator(
            @Value("${app.public-origin}") String publicOrigin,
            @Value("${spring.datasource.url}") String datasourceUrl,
            @Value("${cleancharge.carbon-api.base-url}") String carbonApiUrl
    ) {
        validatePublicOrigin(publicOrigin);
        validateDatasourceUrl(datasourceUrl);
        validateCarbonApiUrl(carbonApiUrl);
    }

    static void validatePublicOrigin(String value) {
        URI origin = parseUri("APP_PUBLIC_ORIGIN", value);
        if (!"https".equalsIgnoreCase(origin.getScheme()) || origin.getHost() == null
                || origin.getUserInfo() != null || (origin.getPath() != null && !origin.getPath().isEmpty() && !"/".equals(origin.getPath()))
                || origin.getQuery() != null || origin.getFragment() != null) {
            throw new IllegalArgumentException("APP_PUBLIC_ORIGIN must be an HTTPS origin without credentials, path, query, or fragment");
        }
    }

    static void validateDatasourceUrl(String value) {
        String jdbcPrefix = "jdbc:";
        if (value == null || !value.startsWith(jdbcPrefix)) {
            throw new IllegalArgumentException("SPRING_DATASOURCE_URL must be a PostgreSQL JDBC URL with TLS verification");
        }
        URI database = parseUri("SPRING_DATASOURCE_URL", value.substring(jdbcPrefix.length()));
        if (!"postgresql".equalsIgnoreCase(database.getScheme()) || database.getHost() == null
                || database.getUserInfo() != null) {
            throw new IllegalArgumentException("SPRING_DATASOURCE_URL must identify PostgreSQL without embedded credentials");
        }

        List<String> sslModes = new ArrayList<>();
        String query = database.getRawQuery();
        if (query != null) {
            for (String parameter : query.split("&")) {
                String[] nameAndValue = parameter.split("=", 2);
                String key = URLDecoder.decode(nameAndValue[0], StandardCharsets.UTF_8);
                if (key.equalsIgnoreCase("user") || key.equalsIgnoreCase("password")) {
                    throw new IllegalArgumentException("SPRING_DATASOURCE_URL must not contain credentials");
                }
                if (key.equalsIgnoreCase("sslmode")) {
                    sslModes.add(nameAndValue.length == 2
                            ? URLDecoder.decode(nameAndValue[1], StandardCharsets.UTF_8)
                            : "");
                }
            }
        }
        if (sslModes.size() != 1 || !"verify-full".equalsIgnoreCase(sslModes.getFirst())) {
            throw new IllegalArgumentException("SPRING_DATASOURCE_URL must set sslmode=verify-full");
        }
    }

    static void validateCarbonApiUrl(String value) {
        URI carbonApi = parseUri("CARBON_API_BASE_URL", value);
        if (!CANONICAL_CARBON_API.equals(carbonApi.toString())) {
            throw new IllegalArgumentException("CARBON_API_BASE_URL must use the canonical HTTPS NESO endpoint");
        }
    }

    private static URI parseUri(String propertyName, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(propertyName + " is required");
        }
        try {
            return URI.create(value.trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(propertyName + " must be a valid URL");
        }
    }
}
