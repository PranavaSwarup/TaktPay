package com.taktpay.payment.withdrawal;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Money going from the wallet to the user's bank. This class is the state machine of the withdrawal saga:
 *
 * <pre>
 * REQUESTED --held--> PAYOUT_PENDING --bank paid--> CAPTURING --captured--> COMPLETED
 *     |                     |
 *     | hold refused        +--bank refused--> RELEASING --released--> FAILED
 *     +-------------------------------------------------------------> FAILED
 * </pre>
 */
@Entity
@Table(name = "withdrawals")
public class Withdrawal {

    public enum Status {
        /** Saved. The wallet has been asked to hold the money. */
        REQUESTED,
        /** The money is on hold. We are waiting for the bank. */
        PAYOUT_PENDING,
        /** The bank paid. The wallet has been asked to remove the held money for good. */
        CAPTURING,
        /** The bank refused. The wallet has been asked to give the held money back. */
        RELEASING,
        COMPLETED,
        FAILED;

        private Set<Status> allowedNext() {
            return switch (this) {
                case REQUESTED -> Set.of(PAYOUT_PENDING, FAILED);
                case PAYOUT_PENDING -> Set.of(CAPTURING, RELEASING);
                case CAPTURING -> Set.of(COMPLETED);
                case RELEASING -> Set.of(FAILED);
                case COMPLETED, FAILED -> Set.of();
            };
        }
    }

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

    protected Withdrawal() {
        // JPA needs an empty constructor. New rows are created by WithdrawalRepository.insertIfNew.
    }

    void moneyHeld() {
        moveTo(Status.PAYOUT_PENDING);
    }

    void holdRefused(String reason) {
        moveTo(Status.FAILED);
        failureReason = reason;
    }

    void bankPaid() {
        moveTo(Status.CAPTURING);
    }

    void bankRefused(String reason) {
        moveTo(Status.RELEASING);
        failureReason = reason;
    }

    void holdCaptured() {
        moveTo(Status.COMPLETED);
    }

    void holdReleased() {
        moveTo(Status.FAILED);
    }

    /** All changes go through here, so no code path can skip a step or change a finished withdrawal. */
    private void moveTo(Status next) {
        if (!status.allowedNext().contains(next)) {
            throw new IllegalStateException("Withdrawal " + id + " cannot go from " + status + " to " + next);
        }
        status = next;
        updatedAt = Instant.now();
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
