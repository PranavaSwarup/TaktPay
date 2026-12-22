package com.taktpay.wallet.withdrawal;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Money set aside for a withdrawal until the bank says yes or no. */
@Entity
@Table(name = "withdrawal_holds")
class WithdrawalHold {

    @Id
    private UUID withdrawalId;
    private UUID userId;
    private long amountPaise;
    @Enumerated(EnumType.STRING)
    private HoldStatus status;
    private Instant createdAt;

    protected WithdrawalHold() {
    }

    WithdrawalHold(UUID withdrawalId, UUID userId, long amountPaise) {
        this.withdrawalId = withdrawalId;
        this.userId = userId;
        this.amountPaise = amountPaise;
        this.status = HoldStatus.HELD;
        this.createdAt = Instant.now();
    }

    void finish(HoldStatus next) {
        if (status != HoldStatus.HELD) {
            throw new IllegalStateException("Hold " + withdrawalId + " is already " + status);
        }
        status = next;
    }

    UUID getWithdrawalId() {
        return withdrawalId;
    }

    UUID getUserId() {
        return userId;
    }

    long getAmountPaise() {
        return amountPaise;
    }

    HoldStatus getStatus() {
        return status;
    }
}
