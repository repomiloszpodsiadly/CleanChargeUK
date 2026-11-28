package com.codibly.cleanchargebackend.identity.application;

import com.codibly.cleanchargebackend.identity.infrastructure.persistence.DemoUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SessionServiceTest {

    @Test
    void databaseFailuresDoNotSilentlyCreateOrAuthenticateAnIdentity() {
        DemoUserRepository repository = mock(DemoUserRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-11-28T12:00:00Z"), ZoneId.of("Europe/London"));
        when(repository.findBySessionTokenHashAndExpiresAtAfter(anyString(), any()))
                .thenThrow(new DataAccessResourceFailureException("sensitive database detail"));
        SessionService service = new SessionService(repository,
                new SessionCreationRateLimiter(clock, 100), clock);

        IdentityUnavailableException failure = assertThrows(IdentityUnavailableException.class,
                () -> service.findActive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"));

        assertEquals("Booking identity persistence is temporarily unavailable", failure.getMessage());
    }
}
