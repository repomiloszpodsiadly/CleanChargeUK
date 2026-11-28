package com.codibly.cleanchargebackend.identity.application;

import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

public record DemoUserPrincipal(UUID userId, Instant expiresAt) implements Principal {

    @Override
    public String getName() {
        return userId.toString();
    }
}
