package com.codibly.cleanchargebackend.identity.application;

import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionTokenCodecTest {

    @Test
    void createsUrlSafeOpaqueTokensAndStoresOnlyTheirSha256Hash() {
        SecureRandom secureRandom = new SecureRandom();
        String first = SessionTokenCodec.newToken(secureRandom);
        String second = SessionTokenCodec.newToken(secureRandom);
        String hash = SessionTokenCodec.sha256Hex(first);

        assertEquals(32, Base64.getUrlDecoder().decode(first).length);
        assertTrue(first.matches("[A-Za-z0-9_-]{43}"));
        assertTrue(hash.matches("[a-f0-9]{64}"));
        assertNotEquals(first, hash);
        assertNotEquals(first, second);
    }
}
