package com.taktpay.common.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional outbox, sending half. Several times a second it sends the unsent rows to Kafka.
 *
 * <p>A crash after sending but before saving "sent" means the event is sent again after the restart.
 * That is called at-least-once delivery, and it is why consumers use {@code Inbox} to skip duplicates.
 */
@Component
public class OutboxRelay {

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final TraceContext traceContext;

    OutboxRelay(OutboxRepository repository, KafkaTemplate<String, String> kafka, TraceContext traceContext,
                MeterRegistry metrics) {
        this.repository = repository;
        this.kafka = kafka;
        this.traceContext = traceContext;
        // A growing backlog means Kafka is down or we can't keep up. Prometheus alerts on it.
        Gauge.builder("taktpay.outbox.pending", repository, OutboxRepository::countBySentAtIsNull).register(metrics);
    }

    @Scheduled(fixedDelayString = "${taktpay.outbox.delay-ms:200}")
    @Transactional
    public void sendPending() throws Exception {
        if (!repository.tryRelayLock()) {
            return; // another copy of this service is already sending
        }
        List<OutboxMessage> pending = repository.findTop200BySentAtIsNullOrderById();
        if (pending.isEmpty()) {
            return;
        }
        List<CompletableFuture<?>> acks = new ArrayList<>();
        for (OutboxMessage message : pending) {
            traceContext.continueFrom(message.getTraceparent(), () ->
                    acks.add(kafka.send(message.getTopic(), message.getMessageKey(), message.getBody())));
        }
        // Wait until Kafka confirms everything. On failure this throws, the transaction rolls back,
        // the rows stay unsent, and the next run tries again.
        CompletableFuture.allOf(acks.toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
        // One UPDATE for the whole batch instead of one per message.
        repository.markSent(pending.stream().map(OutboxMessage::getId).toList(), Instant.now());
    }

    @Scheduled(cron = "0 0 3 * * *")
    @Transactional
    public void deleteOldMessages() {
        repository.deleteSentBefore(Instant.now().minus(Duration.ofDays(7)));
    }
}
