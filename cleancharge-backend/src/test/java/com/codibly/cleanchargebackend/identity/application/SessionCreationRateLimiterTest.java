package com.codibly.cleanchargebackend.identity.application;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionCreationRateLimiterTest {

    @Test
    void enforcesTheConfiguredPerProcessMinuteLimit() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-28T12:30:00Z"), ZoneId.of("Europe/London"));
        SessionCreationRateLimiter limiter = new SessionCreationRateLimiter(clock, 2);

        assertTrue(limiter.tryAcquire());
        assertTrue(limiter.tryAcquire());
        assertFalse(limiter.tryAcquire());
    }
}
