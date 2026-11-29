package com.codibly.cleanchargebackend.identity.application;

import com.codibly.cleanchargebackend.identity.infrastructure.persistence.DemoUserEntity;
import com.codibly.cleanchargebackend.identity.infrastructure.persistence.DemoUserRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class SessionService {

    public static final Duration SESSION_LIFETIME = Duration.ofDays(30);

    private final DemoUserRepository demoUserRepository;
    private final SessionCreationRateLimiter rateLimiter;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();

    public SessionService(DemoUserRepository demoUserRepository, SessionCreationRateLimiter rateLimiter, Clock clock) {
        this.demoUserRepository = demoUserRepository;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
    }

    @Transactional
    public SessionBootstrapResult bootstrap(Optional<String> existingToken) {
        Instant now = clock.instant();
        try {
            if (existingToken.isPresent()) {
                Optional<DemoUserEntity> existing = activeUser(existingToken.get(), now);
                if (existing.isPresent()) {
                    DemoUserEntity user = existing.get();
                    long remainingSeconds = Duration.between(now, user.getExpiresAt()).toSeconds();
                    if (remainingSeconds > 0) {
                        return new SessionBootstrapResult(existingToken.get(), user.getExpiresAt(), remainingSeconds);
                    }
                }
            }

            if (!rateLimiter.tryAcquire()) {
                throw new SessionRateLimitExceededException();
            }

            String token = SessionTokenCodec.newToken(secureRandom);
            Instant expiresAt = now.plus(SESSION_LIFETIME);
            DemoUserEntity user = new DemoUserEntity(UUID.randomUUID(), SessionTokenCodec.sha256Hex(token), now, expiresAt);
            demoUserRepository.saveAndFlush(user);
            return new SessionBootstrapResult(token, expiresAt, SESSION_LIFETIME.toSeconds());
        } catch (SessionRateLimitExceededException exception) {
            throw exception;
        } catch (DataAccessException exception) {
            throw new IdentityUnavailableException(exception);
        }
    }

    @Transactional(readOnly = true)
    public Optional<DemoUserEntity> findActive(String token) {
        try {
            return activeUser(token, clock.instant());
        } catch (DataAccessException exception) {
            throw new IdentityUnavailableException(exception);
        }
    }

    private Optional<DemoUserEntity> activeUser(String token, Instant now) {
        return demoUserRepository.findBySessionTokenHashAndExpiresAtAfter(SessionTokenCodec.sha256Hex(token), now);
    }
}
