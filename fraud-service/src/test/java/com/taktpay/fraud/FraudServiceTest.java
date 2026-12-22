package com.taktpay.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taktpay.common.events.Event.TransferCompleted;
import com.taktpay.common.events.Event.TransferReviewRequested;
import com.taktpay.common.events.Event.TransferReviewed;
import com.taktpay.common.events.EventCodec;
import com.taktpay.common.events.Topics;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;

@SpringBootTest
@Import({Containers.class, FraudServiceTest.DecisionCollector.class})
class FraudServiceTest {

    private static final long JUST_OVER_THRESHOLD = 10_001_00;

    @Autowired FraudService fraudService;
    @Autowired FraudDecisionRepository decisions;
    @Autowired SenderStatsRepository stats;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired EventCodec codec;
    @Autowired DecisionCollector collector;

    private final UUID sender = UUID.randomUUID();

    @Test
    void approvesAnOrdinaryFirstTransfer() {
        FraudDecision decision = review(JUST_OVER_THRESHOLD);

        assertThat(decision.isApproved()).isTrue();
        assertThat(decision.getRiskScore()).isZero();
    }

    @Test
    void allowsExactlyOneLakhButRefusesMore() {
        assertThat(review(1_00_000_00L).isApproved()).isTrue();
        assertThat(review(1_00_000_01L).isApproved()).isFalse();
    }

    @Test
    void refusesABurstOfTransfers() {
        for (int i = 0; i < 16; i++) {
            fraudService.learnFrom(completed(100_00));
        }

        FraudDecision decision = review(JUST_OVER_THRESHOLD);

        assertThat(decision.isApproved()).isFalse();
        assertThat(decision.getReason()).contains("Too many transfers");
    }

    @Test
    void addsUpSeveralMildSuspicions() {
        for (int i = 0; i < 5; i++) {
            fraudService.learnFrom(completed(100_00));
        }
        // 6 transfers in a minute is 40 points, and far above the ₹100 average is 35.
        FraudDecision decision = review(JUST_OVER_THRESHOLD);

        assertThat(decision.getRiskScore()).isEqualTo(75);
        assertThat(decision.isApproved()).isFalse();
    }

    @Test
    void answersOverKafkaOnceEvenWhenTheRequestArrivesTwice() {
        UUID transferId = UUID.randomUUID();
        String message = codec.write(UUID.randomUUID(),
                new TransferReviewRequested(transferId, sender, UUID.randomUUID(), JUST_OVER_THRESHOLD));
        kafka.send(Topics.WALLET_EVENTS, transferId.toString(), message);
        kafka.send(Topics.WALLET_EVENTS, transferId.toString(), message);
        // Same key means same partition, so when this one is processed, both copies above were too.
        TransferCompleted last = completed(500_00);
        kafka.send(Topics.WALLET_EVENTS, transferId.toString(), codec.write(UUID.randomUUID(), last));

        await().atMost(Duration.ofSeconds(30)).until(() -> stats.existsById(sender));
        await().atMost(Duration.ofSeconds(30)).until(() -> !collector.answersFor(transferId).isEmpty());
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3))
                .untilAsserted(() -> assertThat(collector.answersFor(transferId)).hasSize(1));
        assertThat(collector.answersFor(transferId).getFirst().approved()).isTrue();
    }

    private FraudDecision review(long amountPaise) {
        UUID transferId = UUID.randomUUID();
        fraudService.review(new TransferReviewRequested(transferId, sender, UUID.randomUUID(), amountPaise));
        return decisions.findById(transferId).orElseThrow();
    }

    private TransferCompleted completed(long amountPaise) {
        return new TransferCompleted(UUID.randomUUID(), sender, "alice", UUID.randomUUID(), "bob",
                amountPaise, null, Instant.now());
    }

    @TestConfiguration
    static class DecisionCollector {

        private final List<TransferReviewed> answers = new CopyOnWriteArrayList<>();
        @Autowired private EventCodec codec;

        @KafkaListener(topics = Topics.FRAUD_EVENTS, groupId = "test")
        void onMessage(String message) {
            answers.add((TransferReviewed) codec.readEvent(codec.readEnvelope(message)));
        }

        List<TransferReviewed> answersFor(UUID transferId) {
            return answers.stream().filter(a -> a.transferId().equals(transferId)).toList();
        }
    }
}
