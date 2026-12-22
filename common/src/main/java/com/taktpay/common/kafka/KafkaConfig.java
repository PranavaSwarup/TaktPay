package com.taktpay.common.kafka;

import com.taktpay.common.events.Topics;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
class KafkaConfig {

    private static final String DEAD_LETTER_TOPIC = "taktpay.dead-letters";

    /** Creates the topics if they don't exist. Three partitions allow three consumers in parallel. */
    @Bean
    KafkaAdmin.NewTopics topics() {
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name(Topics.USER_EVENTS).partitions(3).replicas(1).build(),
                TopicBuilder.name(Topics.WALLET_EVENTS).partitions(3).replicas(1).build(),
                TopicBuilder.name(Topics.PAYMENT_EVENTS).partitions(3).replicas(1).build(),
                TopicBuilder.name(Topics.FRAUD_EVENTS).partitions(3).replicas(1).build(),
                TopicBuilder.name(DEAD_LETTER_TOPIC).partitions(1).replicas(1).build());
    }

    /**
     * When a listener throws, retry after 0.5s, 1s, 2s, 4s and 8s. If it still fails, park the message on
     * the dead letter topic, so that one bad message doesn't block every message behind it.
     */
    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka) {
        var backOff = new ExponentialBackOffWithMaxRetries(5);
        backOff.setInitialInterval(500);
        backOff.setMultiplier(2);
        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, error) -> new TopicPartition(DEAD_LETTER_TOPIC, 0));
        return new DefaultErrorHandler(recoverer, backOff);
    }
}
