package com.taktpay.wallet.ledger;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One half of a money movement: this account changed by this much. Never updated or deleted. */
@Entity
@Table(name = "ledger_entries")
class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private UUID transactionId;
    private UUID accountId;
    private long amountPaise;
    private Long balanceAfterPaise;
    private Instant createdAt;

    protected LedgerEntry() {
    }

    LedgerEntry(UUID transactionId, UUID accountId, long amountPaise, Long balanceAfterPaise, Instant createdAt) {
        this.transactionId = transactionId;
        this.accountId = accountId;
        this.amountPaise = amountPaise;
        this.balanceAfterPaise = balanceAfterPaise;
        this.createdAt = createdAt;
    }
}
