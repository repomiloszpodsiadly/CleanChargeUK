package com.codibly.cleanchargebackend.energy.infrastructure.resilience;

import java.time.Instant;

/** Deadline propagated only across the bounded synchronous provider load thread. */
public final class ProviderOperationContext {

    private static final ThreadLocal<Instant> DEADLINE = new ThreadLocal<>();

    private ProviderOperationContext() {}

    public static Scope open(Instant deadline) {
        Instant previous = DEADLINE.get();
        DEADLINE.set(deadline);
        return () -> {
            if (previous == null) DEADLINE.remove();
            else DEADLINE.set(previous);
        };
    }

    public static Instant deadlineOr(Instant fallback) {
        Instant deadline = DEADLINE.get();
        return deadline == null ? fallback : deadline;
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override void close();
    }
}
