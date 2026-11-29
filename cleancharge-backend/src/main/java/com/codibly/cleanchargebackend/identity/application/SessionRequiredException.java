package com.codibly.cleanchargebackend.identity.application;

public class SessionRequiredException extends RuntimeException {

    public SessionRequiredException() {
        super("A valid booking session is required");
    }
}
