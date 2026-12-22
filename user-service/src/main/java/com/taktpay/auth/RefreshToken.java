package com.taktpay.auth;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Only the hash of a refresh token is stored, so a stolen database can't be used to log in. */
@Entity
@Table(name = "refresh_tokens")
class RefreshToken {

    @Id
    private UUID id;
    private UUID userId;
    private String tokenHash;
    private Instant expiresAt;
    private Instant revokedAt;

    protected RefreshToken() {
        // JPA needs an empty constructor
    }

    RefreshToken(UUID userId, String tokenHash, Duration lifetime) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.expiresAt = Instant.now().plus(lifetime);
    }

    void revoke() {
        if (revokedAt == null) {
            revokedAt = Instant.now();
        }
    }

    boolean isRevoked() {
        return revokedAt != null;
    }

    boolean isExpired() {
        return expiresAt.isBefore(Instant.now());
    }

    UUID getUserId() {
        return userId;
    }
}
