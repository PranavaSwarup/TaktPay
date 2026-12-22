package com.taktpay.payment.topup;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Money coming from the user's bank into the wallet. */
@Entity
@Table(name = "topups")
public class TopUp {

    public enum Status { PENDING, SUCCEEDED, FAILED }

    @Id
    private UUID id;
    private UUID userId;
    private String idempotencyKey;
    private long amountPaise;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String failureReason;
    private Instant createdAt;
    private Instant updatedAt;

    protected TopUp() {
        // JPA needs an empty constructor. New rows are created by TopUpRepository.insertIfNew.
    }

    void succeed() {
        finish(Status.SUCCEEDED, null);
    }

    void fail(String reason) {
        finish(Status.FAILED, reason);
    }

    private void finish(Status result, String reason) {
        if (status != Status.PENDING) {
            throw new IllegalStateException("Top-up " + id + " already finished as " + status);
        }
        status = result;
        failureReason = reason;
        updatedAt = Instant.now();
    }

    boolean isPending() {
        return status == Status.PENDING;
    }

    public UUID getId() {
        return id;
    }

    UUID getUserId() {
        return userId;
    }

    public long getAmountPaise() {
        return amountPaise;
    }

    Status getStatus() {
        return status;
    }

    String getFailureReason() {
        return failureReason;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}
