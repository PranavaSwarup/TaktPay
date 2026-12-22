package com.taktpay.common.outbox;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** An event waiting in the database to be sent to Kafka. */
@Entity
@Table(name = "outbox")
public class OutboxMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String topic;
    private String messageKey;
    private String body;
    /** The trace that was active when the event was saved, so Zipkin shows one connected story. */
    private String traceparent;
    private Instant createdAt = Instant.now();
    private Instant sentAt;

    protected OutboxMessage() {
        // JPA needs an empty constructor
    }

    OutboxMessage(String topic, String messageKey, String body, String traceparent) {
        this.topic = topic;
        this.messageKey = messageKey;
        this.body = body;
        this.traceparent = traceparent;
    }

    void markSent() {
        this.sentAt = Instant.now();
    }

    String getTopic() {
        return topic;
    }

    String getMessageKey() {
        return messageKey;
    }

    String getBody() {
        return body;
    }

    String getTraceparent() {
        return traceparent;
    }
}
