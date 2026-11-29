package com.codibly.cleanchargebackend.shared.config;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Fails production startup before datasource beans are created when deployment inputs are unsafe. */
@Component
@Profile("prod")
public class ProductionConfigurationValidator implements BeanFactoryPostProcessor, EnvironmentAware {

    private static final String CANONICAL_CARBON_API = "https://api.carbonintensity.org.uk";
    private static final String EXPECTED_DRIVER = "org.postgresql.Driver";
    private static final List<String> UNSUPPORTED_DATASOURCE_OVERRIDES = List.of(
            "spring.datasource.hikari.jdbc-url",
            "spring.datasource.hikari.data-source-class-name",
            "spring.datasource.jndi-name",
            "spring.datasource.type"
    );

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
        validatePublicOrigin(environment.getProperty("app.public-origin"));
        validateSessionCookieSecurity(environment.getProperty("cleancharge.identity.session.cookie-secure"));
        validateDatasourceUrl(environment.getProperty("spring.datasource.url"));
        requireProperty("SPRING_DATASOURCE_USERNAME", environment.getProperty("spring.datasource.username"));
        requireProperty("SPRING_DATASOURCE_PASSWORD", environment.getProperty("spring.datasource.password"));
        validateDatasourceOverrides(environment);
        validateFlywayConnectionOverrides(environment);
        validateCarbonApiUrl(environment.getProperty("cleancharge.carbon-api.base-url"));
    }

    static void validateSessionCookieSecurity(String value) {
        if (!"true".equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("Production session cookies must be Secure");
        }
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
        if (value == null || !value.equals(value.trim()) || !value.startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException("SPRING_DATASOURCE_URL must be a canonical PostgreSQL JDBC URL with TLS verification");
        }
        URI database = parseUri("SPRING_DATASOURCE_URL", value.substring("jdbc:".length()));
        if (!"postgresql".equalsIgnoreCase(database.getScheme()) || database.getHost() == null
                || database.getUserInfo() != null || database.getRawFragment() != null
                || database.getRawPath() == null || database.getRawPath().length() < 2) {
            throw new IllegalArgumentException("SPRING_DATASOURCE_URL must identify PostgreSQL without embedded credentials");
        }

        String query = database.getRawQuery();
        if (query == null || query.isEmpty()) {
            throw new IllegalArgumentException("SPRING_DATASOURCE_URL must set exactly one canonical sslmode=verify-full");
        }

        Set<String> names = new HashSet<>();
        boolean hasCanonicalSslMode = false;
        for (String parameter : query.split("&", -1)) {
            int separator = parameter.indexOf('=');
            if (parameter.isEmpty() || separator <= 0 || separator != parameter.lastIndexOf('=')) {
                throw new IllegalArgumentException("SPRING_DATASOURCE_URL contains a malformed connection parameter");
            }

            String rawName = parameter.substring(0, separator);
            String decodedName = decodeParameter(rawName);
            String normalizedName = decodedName.toLowerCase(Locale.ROOT);
            if (normalizedName.equals("user") || normalizedName.equals("password")) {
                throw new IllegalArgumentException("SPRING_DATASOURCE_URL must not contain credentials");
            }
            if (!names.add(normalizedName)) {
                throw new IllegalArgumentException("SPRING_DATASOURCE_URL must not contain duplicate connection parameters");
            }
            if (!"sslmode".equals(rawName) || !"sslmode".equals(decodedName)) {
                throw new IllegalArgumentException("SPRING_DATASOURCE_URL may contain only canonical sslmode=verify-full");
            }

            String rawValue = parameter.substring(separator + 1);
            String decodedValue = decodeParameter(rawValue);
            if (!"verify-full".equals(rawValue) || !"verify-full".equals(decodedValue)) {
                throw new IllegalArgumentException("SPRING_DATASOURCE_URL must set sslmode=verify-full");
            }
            hasCanonicalSslMode = true;
        }

        if (!hasCanonicalSslMode) {
            throw new IllegalArgumentException("SPRING_DATASOURCE_URL must set exactly one canonical sslmode=verify-full");
        }
    }

    static void validateDatasourceOverrides(Environment environment) {
        Map<String, Object> driverProperties = Binder.get(environment)
                .bind("spring.datasource.hikari.data-source-properties", Bindable.mapOf(String.class, Object.class))
                .orElse(Map.of());
        if (!driverProperties.isEmpty() || hasDriverPropertyOverrides(environment)) {
            throw new IllegalArgumentException("PostgreSQL driver properties must be configured only in SPRING_DATASOURCE_URL");
        }

        for (String property : UNSUPPORTED_DATASOURCE_OVERRIDES) {
            if (isPropertySet(environment, property)) {
                throw new IllegalArgumentException("Production datasource override is not supported: " + property);
            }
        }

        String driverProperty = "spring.datasource.driver-class-name";
        String driverClassName = propertyValue(environment, driverProperty);
        if (isPropertySet(environment, driverProperty)
                && (driverClassName == null || !EXPECTED_DRIVER.equals(driverClassName.trim()))) {
            throw new IllegalArgumentException("Production datasource must use the PostgreSQL JDBC driver");
        }
    }

    static void validateFlywayConnectionOverrides(Environment environment) {
        for (String property : List.of(
                "spring.flyway.url",
                "spring.flyway.user",
                "spring.flyway.password",
                "spring.flyway.driver-class-name"
        )) {
            if (isPropertySet(environment, property)) {
                throw new IllegalArgumentException("Production Flyway connection override is not supported: " + property);
            }
        }
    }

    private static boolean hasDriverPropertyOverrides(Environment environment) {
        if (!(environment instanceof ConfigurableEnvironment configurableEnvironment)) {
            return false;
        }
        String propertyPrefix = "spring.datasource.hikari.data-source-properties";
        String normalizedPropertyPrefix = "spring.datasource.hikari.datasourceproperties";
        String environmentPrefix = "SPRING_DATASOURCE_HIKARI_DATASOURCEPROPERTIES";
        String underscoreEnvironmentPrefix = "SPRING_DATASOURCE_HIKARI_DATA_SOURCE_PROPERTIES";
        for (PropertySource<?> source : configurableEnvironment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String name : enumerable.getPropertyNames()) {
                    String lowerName = name.toLowerCase(Locale.ROOT);
                    String upperName = name.toUpperCase(Locale.ROOT);
                    if (lowerName.startsWith(propertyPrefix + ".")
                            || lowerName.startsWith(propertyPrefix + "[")
                            || lowerName.startsWith(normalizedPropertyPrefix + ".")
                            || lowerName.startsWith(normalizedPropertyPrefix + "[")
                            || upperName.equals(environmentPrefix)
                            || upperName.startsWith(environmentPrefix + "_")
                            || upperName.equals(underscoreEnvironmentPrefix)
                            || upperName.startsWith(underscoreEnvironmentPrefix + "_")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isPropertySet(Environment environment, String property) {
        if (environment.containsProperty(property)) {
            return true;
        }
        String environmentName = property.toUpperCase(Locale.ROOT).replace('.', '_');
        String compactEnvironmentName = environmentName.replace("-", "");
        String separatedEnvironmentName = environmentName.replace('-', '_');
        if (!(environment instanceof ConfigurableEnvironment configurableEnvironment)) {
            return false;
        }
        for (PropertySource<?> source : configurableEnvironment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String name : enumerable.getPropertyNames()) {
                    if (name.equalsIgnoreCase(property) || name.equalsIgnoreCase(compactEnvironmentName)
                            || name.equalsIgnoreCase(separatedEnvironmentName)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static String propertyValue(Environment environment, String property) {
        String value = environment.getProperty(property);
        if (value != null || !(environment instanceof ConfigurableEnvironment configurableEnvironment)) {
            return value;
        }
        String environmentName = property.toUpperCase(Locale.ROOT).replace('.', '_');
        String compactEnvironmentName = environmentName.replace("-", "");
        String separatedEnvironmentName = environmentName.replace('-', '_');
        for (PropertySource<?> source : configurableEnvironment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String name : enumerable.getPropertyNames()) {
                    if (name.equalsIgnoreCase(compactEnvironmentName) || name.equalsIgnoreCase(separatedEnvironmentName)) {
                        Object sourceValue = source.getProperty(name);
                        return sourceValue == null ? null : sourceValue.toString();
                    }
                }
            }
        }
        return null;
    }

    static void validateCarbonApiUrl(String value) {
        URI carbonApi = parseUri("CARBON_API_BASE_URL", value);
        if (!CANONICAL_CARBON_API.equals(carbonApi.toString())) {
            throw new IllegalArgumentException("CARBON_API_BASE_URL must use the canonical HTTPS NESO endpoint");
        }
    }

    private static void requireProperty(String name, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    private static String decodeParameter(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("SPRING_DATASOURCE_URL contains malformed URL encoding");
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
