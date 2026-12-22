package com.taktpay.common.outbox;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.EventCodec;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional outbox, writing half.
 *
 * <p>Problem: "update the database, then send to Kafka" can crash between the two steps, and then the
 * other services never hear about the change. Solution: save the event as a row in the same database
 * transaction as the change. Both are saved or neither is. {@link OutboxRelay} sends the rows later.
 */
@Service
public class Outbox {

    private final OutboxRepository repository;
    private final EventCodec codec;
    private final TraceContext traceContext;

    Outbox(OutboxRepository repository, EventCodec codec, TraceContext traceContext) {
        this.repository = repository;
        this.codec = codec;
        this.traceContext = traceContext;
    }

    /**
     * @param key events with the same key stay in order, because Kafka puts them in the same partition
     */
    // MANDATORY makes this fail loudly if the caller forgot to open a transaction.
    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(String topic, UUID key, Event event) {
        String body = codec.write(UUID.randomUUID(), event);
        repository.save(new OutboxMessage(topic, key.toString(), body, traceContext.current()));
    }
}
