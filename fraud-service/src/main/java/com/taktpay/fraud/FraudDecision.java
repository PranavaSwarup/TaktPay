package com.taktpay.fraud;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Kept so that support staff can later explain why a transfer was refused. */
@Entity
@Table(name = "fraud_decisions")
public class FraudDecision {

    @Id
    private UUID transferId;
    private UUID senderId;
    private long amountPaise;
    private int riskScore;
    private boolean approved;
    private String reason;
    private Instant decidedAt = Instant.now();

    protected FraudDecision() {
        // JPA needs an empty constructor
    }

    FraudDecision(UUID transferId, UUID senderId, long amountPaise, int riskScore, boolean approved,
                  String reason) {
        this.transferId = transferId;
        this.senderId = senderId;
        this.amountPaise = amountPaise;
        this.riskScore = riskScore;
        this.approved = approved;
        this.reason = reason;
    }

    public int getRiskScore() {
        return riskScore;
    }

    public boolean isApproved() {
        return approved;
    }

    public String getReason() {
        return reason;
    }
}
