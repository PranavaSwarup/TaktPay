package com.taktpay.wallet.transfer;

import com.taktpay.wallet.account.Account;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "transfers")
public class Transfer implements Persistable<UUID> {

    @Id
    private UUID id;
    private UUID senderId;
    private String senderHandle;
    private UUID receiverId;
    private String receiverHandle;
    private long amountPaise;
    private String note;
    @Enumerated(EnumType.STRING)
    private TransferStatus status;
    private String failureReason;
    private String idempotencyKey;
    private Instant createdAt;
    private Instant updatedAt;
    @Transient
    private boolean isNew;

    protected Transfer() {
    }

    Transfer(Account sender, Account receiver, long amountPaise, String note, TransferStatus status,
             String idempotencyKey) {
        this.id = UUID.randomUUID();
        this.senderId = sender.getUserId();
        this.senderHandle = sender.getHandle();
        this.receiverId = receiver.getUserId();
        this.receiverHandle = receiver.getHandle();
        this.amountPaise = amountPaise;
        this.note = note;
        this.status = status;
        this.idempotencyKey = idempotencyKey;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
        this.isNew = true;
    }

    void complete() {
        leaveReview(TransferStatus.COMPLETED);
    }

    void reject(String reason) {
        leaveReview(TransferStatus.REJECTED);
        this.failureReason = reason;
    }

    private void leaveReview(TransferStatus next) {
        if (status != TransferStatus.PENDING_REVIEW) {
            throw new IllegalStateException("Transfer " + id + " is already " + status);
        }
        this.status = next;
        this.updatedAt = Instant.now();
    }

    boolean isSameRequest(String toHandle, long amountPaise, String note) {
        return receiverHandle.equals(toHandle) && this.amountPaise == amountPaise && Objects.equals(this.note, note);
    }

    boolean involves(UUID userId) {
        return senderId.equals(userId) || receiverId.equals(userId);
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public UUID getSenderId() {
        return senderId;
    }

    public String getSenderHandle() {
        return senderHandle;
    }

    public UUID getReceiverId() {
        return receiverId;
    }

    public String getReceiverHandle() {
        return receiverHandle;
    }

    public long getAmountPaise() {
        return amountPaise;
    }

    public String getNote() {
        return note;
    }

    public TransferStatus getStatus() {
        return status;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
