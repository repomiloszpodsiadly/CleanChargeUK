package com.codibly.cleanchargebackend.identity.infrastructure.web;

public class AmbiguousSessionCookieException extends RuntimeException {

    public AmbiguousSessionCookieException() {
        super("Ambiguous booking session cookie");
    }
}
