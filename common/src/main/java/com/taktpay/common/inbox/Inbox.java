package com.taktpay.common.inbox;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.EventCodec;
import com.taktpay.common.events.EventEnvelope;
import java.util.function.Consumer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes consumers idempotent: Kafka may deliver an event twice, but its effect happens once.
 *
 * <p>The event id is saved in the same transaction as the work. If the id is already there, the event was
 * handled before and is skipped. If the work fails, the id is rolled back too, so a retry can succeed.
 */
@Service
public class Inbox {

    private final JdbcClient jdbc;
    private final EventCodec codec;

    public Inbox(JdbcClient jdbc, EventCodec codec) {
        this.jdbc = jdbc;
        this.codec = codec;
    }

    @Transactional
    public void handleOnce(String message, Consumer<Event> handler) {
        EventEnvelope envelope = codec.readEnvelope(message);
        int inserted = jdbc.sql("insert into processed_events (event_id) values (?) on conflict do nothing")
                .param(envelope.id())
                .update();
        if (inserted == 0) {
            return;
        }
        handler.accept(codec.readEvent(envelope));
    }
}
