package com.codibly.cleanchargebackend.identity.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;

public interface DemoUserRepository extends JpaRepository<DemoUserEntity, UUID> {

    Optional<DemoUserEntity> findBySessionTokenHashAndExpiresAtAfter(String sessionTokenHash, Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select user from DemoUserEntity user where user.id = :id")
    Optional<DemoUserEntity> findByIdForUpdate(@Param("id") UUID id);
}
