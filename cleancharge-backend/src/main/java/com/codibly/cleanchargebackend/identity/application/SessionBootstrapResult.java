package com.codibly.cleanchargebackend.identity.application;

import java.time.Instant;

/** Internal result; the token is used only to set the HttpOnly cookie. */
public record SessionBootstrapResult(String token, Instant expiresAt, long maxAgeSeconds) {
}
