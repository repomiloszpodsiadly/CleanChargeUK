package com.codibly.cleanchargebackend.identity.application;

public class SessionRateLimitExceededException extends RuntimeException {

    public SessionRateLimitExceededException() {
        super("Session creation rate limit exceeded");
    }
}
