package com.taktpay.assistant;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One finished movement of money, as one user sees it. A transfer is two rows: OUT and IN. */
@Entity
@Table(name = "transactions")
public class Transaction {

    enum Kind { TRANSFER, TOP_UP, WITHDRAWAL }

    enum Direction { IN, OUT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private UUID userId;
    @Enumerated(EnumType.STRING)
    private Kind kind;
    @Enumerated(EnumType.STRING)
    private Direction direction;
    /** The other person's handle, or null when the other side is the bank. */
    private String counterparty;
    private long amountPaise;
    private String note;
    private Instant occurredAt;

    protected Transaction() {
        // JPA needs an empty constructor
    }

    Transaction(UUID userId, Kind kind, Direction direction, String counterparty, long amountPaise,
                String note, Instant occurredAt) {
        this.userId = userId;
        this.kind = kind;
        this.direction = direction;
        this.counterparty = counterparty;
        this.amountPaise = amountPaise;
        this.note = note;
        this.occurredAt = occurredAt;
    }

    Kind getKind() {
        return kind;
    }

    Direction getDirection() {
        return direction;
    }

    String getCounterparty() {
        return counterparty;
    }

    long getAmountPaise() {
        return amountPaise;
    }

    String getNote() {
        return note;
    }

    Instant getOccurredAt() {
        return occurredAt;
    }
}
