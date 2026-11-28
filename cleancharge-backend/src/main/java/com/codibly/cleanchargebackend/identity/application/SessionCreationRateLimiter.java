package com.codibly.cleanchargebackend.identity.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Bounded process-wide limiter; deliberately does not trust forwarded client IP headers. */
@Component
public class SessionCreationRateLimiter {

    private final Clock clock;
    private final int maximumPerMinute;
    private Instant currentWindow;
    private int creationsInWindow;

    public SessionCreationRateLimiter(
            Clock clock,
            @Value("${cleancharge.identity.session.creation-limit-per-minute:100}") int maximumPerMinute
    ) {
        if (maximumPerMinute < 1) {
            throw new IllegalArgumentException("Session creation limit must be positive");
        }
        this.clock = clock;
        this.maximumPerMinute = maximumPerMinute;
    }

    public synchronized boolean tryAcquire() {
        Instant window = clock.instant().truncatedTo(ChronoUnit.MINUTES);
        if (!window.equals(currentWindow)) {
            currentWindow = window;
            creationsInWindow = 0;
        }
        if (creationsInWindow >= maximumPerMinute) {
            return false;
        }
        creationsInWindow++;
        return true;
    }
}
