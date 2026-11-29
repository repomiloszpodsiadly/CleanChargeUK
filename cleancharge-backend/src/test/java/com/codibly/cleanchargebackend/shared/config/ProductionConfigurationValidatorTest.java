package com.codibly.cleanchargebackend.shared.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import javax.sql.DataSource;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ProductionConfigurationValidatorTest {

    private static final String VALID_DATABASE_URL =
            "jdbc:postgresql://direct.example/cleancharge?sslmode=verify-full";
    private static final AtomicBoolean DATA_SOURCE_CREATED = new AtomicBoolean();

    private final ApplicationContextRunner productionContext = new ApplicationContextRunner()
            .withUserConfiguration(ValidatorOnlyConfiguration.class)
            .withPropertyValues("spring.profiles.active=prod")
            .withInitializer(new ConfigDataApplicationContextInitializer());

    @Test
    void productionProfileLoadsOnlyWhenRequiredSettingsArePresentAndValid() {
        productionContext.withPropertyValues(
                        "APP_PUBLIC_ORIGIN=https://cleancharge.example",
                        "SPRING_DATASOURCE_URL=" + VALID_DATABASE_URL,
                        "SPRING_DATASOURCE_USERNAME=ci-user",
                        "SPRING_DATASOURCE_PASSWORD=ci-only-placeholder",
                        "CARBON_API_BASE_URL=https://api.carbonintensity.org.uk")
                .run(context -> org.assertj.core.api.Assertions.assertThat(context).hasNotFailed());

        productionContext.withPropertyValues(
                        "APP_PUBLIC_ORIGIN=",
                        "SPRING_DATASOURCE_URL=" + VALID_DATABASE_URL,
                        "SPRING_DATASOURCE_USERNAME=ci-user",
                        "SPRING_DATASOURCE_PASSWORD=ci-only-placeholder",
                        "CARBON_API_BASE_URL=https://api.carbonintensity.org.uk")
                .run(context -> org.assertj.core.api.Assertions.assertThat(context)
                        .hasFailed()
                        .getFailure().hasMessage("APP_PUBLIC_ORIGIN is required"));

        productionContext.withPropertyValues(
                        "APP_PUBLIC_ORIGIN=https://cleancharge.example",
                        "SPRING_DATASOURCE_URL=jdbc:postgresql://direct.example/cleancharge?sslmode=require",
                        "SPRING_DATASOURCE_USERNAME=ci-user",
                        "SPRING_DATASOURCE_PASSWORD=ci-only-placeholder",
                        "CARBON_API_BASE_URL=https://api.carbonintensity.org.uk")
                .run(context -> org.assertj.core.api.Assertions.assertThat(context)
                        .hasFailed()
                        .getFailure().hasMessage("SPRING_DATASOURCE_URL must set sslmode=verify-full"));
    }

    @Test
    void validatorIsInactiveOutsideProduction() {
        new ApplicationContextRunner()
                .withUserConfiguration(ValidatorOnlyConfiguration.class)
                .withPropertyValues("spring.profiles.active=local")
                .run(context -> org.assertj.core.api.Assertions.assertThat(context).hasNotFailed());
    }

    @Test
    void acceptsProductionOriginDatabaseTlsAndCanonicalProviderUrl() {
        assertThatCode(() -> {
            ProductionConfigurationValidator.validatePublicOrigin("https://cleancharge.example");
            ProductionConfigurationValidator.validateSessionCookieSecurity("true");
            ProductionConfigurationValidator.validateDatasourceUrl(VALID_DATABASE_URL);
            ProductionConfigurationValidator.validateCarbonApiUrl("https://api.carbonintensity.org.uk");
        })
                .doesNotThrowAnyException();
    }

    @Test
    void requiresSecureSessionCookiesInProduction() {
        for (String value : new String[]{null, "false", "0", " true"}) {
            assertThatThrownBy(() -> ProductionConfigurationValidator.validateSessionCookieSecurity(value))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Production session cookies must be Secure");
        }
    }

    @Test
    void requiresAnHttpsOriginWithoutPathOrCredentials() {
        for (String origin : new String[]{null, "", "http://cleancharge.example",
                "https://user:password@cleancharge.example", "https://cleancharge.example/path",
                "https://cleancharge.example?x=1", "https://cleancharge.example#fragment"}) {
            assertThatThrownBy(() -> ProductionConfigurationValidator.validatePublicOrigin(origin))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("APP_PUBLIC_ORIGIN");
        }
    }

    @Test
    void requiresPostgresAndFullHostnameTlsVerificationWithoutEmbeddedCredentials() {
        for (String url : new String[]{null, "jdbc:mysql://db.example/cleancharge",
                "jdbc:postgresql://user:password@db.example/cleancharge?sslmode=verify-full",
                "jdbc:postgresql://db.example/cleancharge?sslmode=require",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify-full&sslmode=verify-full",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify-full&password=TOP_SECRET",
                "jdbc:postgresql://db.example/cleancharge?%73slmode=verify-full",
                "jdbc:postgresql://db.example/cleancharge?SSLmode=verify-full",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify%2dfull",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify-full&sslfactory=untrusted.Factory",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify-full&sslhostnameverifier=untrusted.Verifier",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify-full&ssl=true",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify-full&%73slmode=require",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify-full&%70assword=TOP_SECRET",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify%ZZ",
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify-full&"}) {
            assertThatThrownBy(() -> ProductionConfigurationValidator.validateDatasourceUrl(url))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("SPRING_DATASOURCE_URL")
                    .satisfies(error -> org.assertj.core.api.Assertions.assertThat(error.getMessage())
                            .doesNotContain("TOP_SECRET"));
        }
    }

    @Test
    void rejectsDatasourcePropertyOverridesThatCanChangeTheEffectiveDriverOrUrl() {
        assertThatThrownBy(() -> ProductionConfigurationValidator.validateDatasourceOverrides(
                new MockEnvironment().withProperty(
                        "spring.datasource.hikari.data-source-properties.sslmode", "require")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("PostgreSQL driver properties must be configured only in SPRING_DATASOURCE_URL");

        assertThatThrownBy(() -> ProductionConfigurationValidator.validateDatasourceOverrides(
                new MockEnvironment().withProperty("spring.datasource.hikari.jdbc-url", "jdbc:postgresql://other/db")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Production datasource override is not supported: spring.datasource.hikari.jdbc-url");

        assertThatThrownBy(() -> ProductionConfigurationValidator.validateDatasourceOverrides(
                new MockEnvironment().withProperty("spring.datasource.driver-class-name", "untrusted.Driver")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Production datasource must use the PostgreSQL JDBC driver");

        assertThatCode(() -> ProductionConfigurationValidator.validateDatasourceOverrides(
                new MockEnvironment().withProperty("spring.datasource.driver-class-name", "org.postgresql.Driver")))
                .doesNotThrowAnyException();

        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-env", Map.of(
                "SPRING_DATASOURCE_HIKARI_DATA_SOURCE_PROPERTIES_SSLMODE", "require")));
        assertThatThrownBy(() -> ProductionConfigurationValidator.validateDatasourceOverrides(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("PostgreSQL driver properties must be configured only in SPRING_DATASOURCE_URL");

        MockEnvironment canonicalEnvironment = new MockEnvironment();
        canonicalEnvironment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-env", Map.of(
                "SPRING_DATASOURCE_HIKARI_DATASOURCEPROPERTIES_SSLMODE", "require")));
        assertThatThrownBy(() -> ProductionConfigurationValidator.validateDatasourceOverrides(canonicalEnvironment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("PostgreSQL driver properties must be configured only in SPRING_DATASOURCE_URL");

        MockEnvironment jdbcUrlEnvironment = new MockEnvironment();
        jdbcUrlEnvironment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-env", Map.of(
                "SPRING_DATASOURCE_HIKARI_JDBCURL", "jdbc:postgresql://other/db")));
        assertThatThrownBy(() -> ProductionConfigurationValidator.validateDatasourceOverrides(jdbcUrlEnvironment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Production datasource override is not supported: spring.datasource.hikari.jdbc-url");

        MockEnvironment validDriverEnvironment = new MockEnvironment();
        validDriverEnvironment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-env", Map.of(
                "SPRING_DATASOURCE_DRIVERCLASSNAME", "org.postgresql.Driver")));
        assertThatCode(() -> ProductionConfigurationValidator.validateDatasourceOverrides(validDriverEnvironment))
                .doesNotThrowAnyException();
    }

    @Test
    void usesThePrimaryDatasourceForFlywayAndRejectsConnectionOverrides() {
        assertThatCode(() -> ProductionConfigurationValidator.validateFlywayConnectionOverrides(new MockEnvironment()))
                .doesNotThrowAnyException();

        for (String property : new String[]{"spring.flyway.url", "spring.flyway.user", "spring.flyway.password",
                "spring.flyway.driver-class-name"}) {
            MockEnvironment environment = new MockEnvironment().withProperty(property, "override");
            assertThatThrownBy(() -> ProductionConfigurationValidator.validateFlywayConnectionOverrides(environment))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Production Flyway connection override is not supported: " + property);
        }

        MockEnvironment environmentVariables = new MockEnvironment();
        environmentVariables.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-env", Map.of(
                "SPRING_FLYWAY_URL", "jdbc:postgresql://unverified/db?sslmode=require")));
        assertThatThrownBy(() -> ProductionConfigurationValidator.validateFlywayConnectionOverrides(environmentVariables))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Production Flyway connection override is not supported: spring.flyway.url");
    }

    @Test
    void rejectsUnsafeConfigurationBeforeDatasourceBeansCanInitialize() {
        DATA_SOURCE_CREATED.set(false);
        productionContext.withPropertyValues(
                        "APP_PUBLIC_ORIGIN=https://cleancharge.example",
                        "SPRING_DATASOURCE_URL=jdbc:postgresql://direct.example/cleancharge?sslmode=require",
                        "SPRING_DATASOURCE_USERNAME=ci-user",
                        "SPRING_DATASOURCE_PASSWORD=ci-only-placeholder",
                        "CARBON_API_BASE_URL=https://api.carbonintensity.org.uk")
                .run(context -> org.assertj.core.api.Assertions.assertThat(context)
                        .hasFailed()
                        .getFailure().hasMessage("SPRING_DATASOURCE_URL must set sslmode=verify-full"));

        org.assertj.core.api.Assertions.assertThat(DATA_SOURCE_CREATED).isFalse();
    }

    @Test
    void rejectsSeparateFlywayConnectionBeforeDatasourceBeansCanInitialize() {
        DATA_SOURCE_CREATED.set(false);
        productionContext.withPropertyValues(
                        "APP_PUBLIC_ORIGIN=https://cleancharge.example",
                        "CLEANCHARGE_IDENTITY_SESSION_COOKIE_SECURE=true",
                        "SPRING_DATASOURCE_URL=" + VALID_DATABASE_URL,
                        "SPRING_DATASOURCE_USERNAME=ci-user",
                        "SPRING_DATASOURCE_PASSWORD=ci-only-placeholder",
                        "SPRING_FLYWAY_URL=jdbc:postgresql://unverified.example/cleancharge?sslmode=require",
                        "CARBON_API_BASE_URL=https://api.carbonintensity.org.uk")
                .run(context -> org.assertj.core.api.Assertions.assertThat(context)
                        .hasFailed()
                        .getFailure().hasMessage("Production Flyway connection override is not supported: spring.flyway.url"));

        org.assertj.core.api.Assertions.assertThat(DATA_SOURCE_CREATED).isFalse();
    }

    @Test
    void requiresTheCanonicalHttpsNesoEndpoint() {
        for (String url : new String[]{null, "http://api.carbonintensity.org.uk",
                "https://example.test", "https://api.carbonintensity.org.uk/"}) {
            assertThatThrownBy(() -> ProductionConfigurationValidator.validateCarbonApiUrl(url))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("CARBON_API_BASE_URL");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import(ProductionConfigurationValidator.class)
    static class ValidatorOnlyConfiguration {
        @org.springframework.context.annotation.Bean
        DataSource dataSource() {
            DATA_SOURCE_CREATED.set(true);
            return mock(DataSource.class);
        }
    }
}
