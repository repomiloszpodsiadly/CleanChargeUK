package com.codibly.cleanchargebackend.identity.application;

public class IdentityUnavailableException extends RuntimeException {

    public IdentityUnavailableException(Throwable cause) {
        super("Booking identity persistence is temporarily unavailable", cause);
    }
}
