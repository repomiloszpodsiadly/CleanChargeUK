package com.codibly.cleanchargebackend.identity.api.dto;

import java.time.Instant;

public record SessionBootstrapResponse(Instant expiresAt) {
}
