package com.codibly.cleanchargebackend.identity.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "demo_users", schema = "cleancharge")
public class DemoUserEntity {

    @Id
    @Column(nullable = false)
    private UUID id;

    @Column(name = "session_token_hash", nullable = false, unique = true, length = 64)
    private String sessionTokenHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected DemoUserEntity() {
    }

    public DemoUserEntity(UUID id, String sessionTokenHash, Instant createdAt, Instant expiresAt) {
        this.id = id;
        this.sessionTokenHash = sessionTokenHash;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public UUID getId() {
        return id;
    }

    public String getSessionTokenHash() {
        return sessionTokenHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
