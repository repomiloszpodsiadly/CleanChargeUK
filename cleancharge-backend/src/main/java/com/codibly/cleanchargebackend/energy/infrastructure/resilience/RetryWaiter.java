package com.codibly.cleanchargebackend.energy.infrastructure.resilience;

import java.time.Duration;

@FunctionalInterface
public interface RetryWaiter {
    void await(Duration delay) throws InterruptedException;
}
