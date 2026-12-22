package com.taktpay.common.kafka;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.stereotype.Component;

/**
 * Sends the parked messages again: POST /actuator/deadletters. Use it after fixing what made them fail.
 *
 * <p>Each message goes back to its original topic, so services that handled it the first time see it again.
 * That is harmless, because their {@code Inbox} remembers the event id and skips it.
 *
 * <p>The gateway doesn't forward /actuator, so only someone on the server itself can call this.
 */
@Component
@Endpoint(id = "deadletters")
class DeadLetterEndpoint {

    private static final TopicPartition PARKED = new TopicPartition(KafkaConfig.DEAD_LETTER_TOPIC, 0);

    private final ConsumerFactory<String, String> consumers;
    private final KafkaTemplate<String, String> kafka;

    DeadLetterEndpoint(ConsumerFactory<String, String> consumers, KafkaTemplate<String, String> kafka) {
        this.consumers = consumers;
        this.kafka = kafka;
    }

    @WriteOperation
    public synchronized Map<String, Integer> replay() {
        int replayed = 0;
        // The group remembers how far earlier replays got, so nothing is sent twice.
        try (Consumer<String, String> consumer = consumers.createConsumer("dead-letter-replay", "")) {
            consumer.assign(List.of(PARKED));
            // Stop at today's end. A message that fails again is parked again, and must not cause a loop.
            long end = consumer.endOffsets(List.of(PARKED)).get(PARKED);
            while (consumer.position(PARKED) < end) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofSeconds(1));
                for (ConsumerRecord<String, String> record : records) {
                    kafka.send(originalTopic(record), record.key(), record.value()).join();
                    replayed++;
                }
                consumer.commitSync();
            }
        }
        return Map.of("replayed", replayed);
    }

    private static String originalTopic(ConsumerRecord<String, String> record) {
        byte[] topic = record.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_TOPIC).value();
        return new String(topic, StandardCharsets.UTF_8);
    }
}
