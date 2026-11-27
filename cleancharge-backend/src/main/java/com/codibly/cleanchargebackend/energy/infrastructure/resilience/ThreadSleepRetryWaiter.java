package com.codibly.cleanchargebackend.energy.infrastructure.resilience;

import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class ThreadSleepRetryWaiter implements RetryWaiter {

    @Override
    public void await(Duration delay) throws InterruptedException {
        long millis = delay.toMillis();
        int nanos = (int) (delay.minusMillis(millis).toNanos());
        Thread.sleep(millis, nanos);
    }
}
