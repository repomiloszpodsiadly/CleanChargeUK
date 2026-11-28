package com.codibly.cleanchargebackend.shared.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AllowedOriginPolicyTest {

    @Test
    void localPolicyAcceptsOnlyConfiguredExactOrigins() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("app.allowed-write-origins", "http://localhost:3000,http://127.0.0.1:4200");
        AllowedOriginPolicy policy = new AllowedOriginPolicy(environment);

        assertTrue(policy.allows("http://localhost:3000"));
        assertFalse(policy.allows("http://localhost:80"));
        assertTrue(policy.allows("http://127.0.0.1:4200"));
        assertFalse(policy.allows("null"));
        assertFalse(policy.allows("http://localhost:3000.attacker.test"));
        assertFalse(policy.allows("http://localhost:3000/path"));
        assertFalse(policy.allows("http://user@localhost:3000"));
    }

    @Test
    void productionUsesOnlyTheConfiguredHttpsPublicOrigin() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("app.public-origin", "https://cleancharge.example")
                .withProperty("app.allowed-write-origins", "http://localhost:3000");
        environment.setActiveProfiles("prod");
        AllowedOriginPolicy policy = new AllowedOriginPolicy(environment);

        assertTrue(policy.allows("https://cleancharge.example"));
        assertTrue(policy.allows("https://cleancharge.example:443"));
        assertFalse(policy.allows("http://cleancharge.example"));
        assertFalse(policy.allows("http://localhost:3000"));
    }
}
