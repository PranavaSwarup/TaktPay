package com.taktpay.wallet.ledger;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "ledger_transactions")
class LedgerTransaction implements Persistable<UUID> {

    @Id
    private UUID id;
    @Enumerated(EnumType.STRING)
    private LedgerKind kind;
    private UUID referenceId;
    private Instant createdAt;

    protected LedgerTransaction() {
    }

    LedgerTransaction(LedgerKind kind, UUID referenceId, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.kind = kind;
        this.referenceId = referenceId;
        this.createdAt = createdAt;
    }

    @Override
    public UUID getId() {
        return id;
    }

    /** We choose the id ourselves and never update, so save() should insert without a lookup first. */
    @Override
    @Transient
    public boolean isNew() {
        return true;
    }
}
