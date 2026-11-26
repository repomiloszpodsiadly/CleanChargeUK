package com.codibly.cleanchargebackend.shared.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionConfigurationValidatorTest {

    private static final String VALID_DATABASE_URL =
            "jdbc:postgresql://direct.example/cleancharge?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory";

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
                        .getFailure().hasRootCauseMessage("APP_PUBLIC_ORIGIN is required"));

        productionContext.withPropertyValues(
                        "APP_PUBLIC_ORIGIN=https://cleancharge.example",
                        "SPRING_DATASOURCE_URL=jdbc:postgresql://direct.example/cleancharge?sslmode=require",
                        "SPRING_DATASOURCE_USERNAME=ci-user",
                        "SPRING_DATASOURCE_PASSWORD=ci-only-placeholder",
                        "CARBON_API_BASE_URL=https://api.carbonintensity.org.uk")
                .run(context -> org.assertj.core.api.Assertions.assertThat(context)
                        .hasFailed()
                        .getFailure().hasRootCauseMessage("SPRING_DATASOURCE_URL must set sslmode=verify-full"));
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
        assertThatCode(() -> new ProductionConfigurationValidator(
                "https://cleancharge.example", VALID_DATABASE_URL, "https://api.carbonintensity.org.uk"))
                .doesNotThrowAnyException();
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
                "jdbc:postgresql://db.example/cleancharge?sslmode=verify-full&password=secret"}) {
            assertThatThrownBy(() -> ProductionConfigurationValidator.validateDatasourceUrl(url))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("SPRING_DATASOURCE_URL");
        }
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
    static class ValidatorOnlyConfiguration {}
}
