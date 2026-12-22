package com.taktpay.fraud;

import com.taktpay.common.events.Event.TransferCompleted;
import com.taktpay.common.events.Event.TransferReviewRequested;
import com.taktpay.common.events.Event.TransferReviewed;
import com.taktpay.common.events.Topics;
import com.taktpay.common.outbox.Outbox;
import com.taktpay.fraud.rules.FraudRule;
import com.taktpay.fraud.rules.FraudRule.Finding;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Scores transfers and tells wallet-service whether to complete them. */
@Service
public class FraudService {

    /** A transfer with this score or more is refused. */
    static final int REJECT_FROM_SCORE = 70;

    private final List<FraudRule> rules;
    private final VelocityCounter velocity;
    private final SenderStatsRepository statsRepository;
    private final FraudDecisionRepository decisions;
    private final Outbox outbox;

    FraudService(List<FraudRule> rules, VelocityCounter velocity, SenderStatsRepository statsRepository,
                 FraudDecisionRepository decisions, Outbox outbox) {
        this.rules = rules;
        this.velocity = velocity;
        this.statsRepository = statsRepository;
        this.decisions = decisions;
        this.outbox = outbox;
    }

    @Transactional
    public void review(TransferReviewRequested transfer) {
        velocity.record(transfer.senderId(), transfer.transferId());

        List<Finding> findings = rules.stream()
                .map(rule -> rule.check(transfer))
                .flatMap(Optional::stream)
                .toList();
        // Points add up, so two mild suspicions together can be enough to refuse.
        int score = Math.min(100, findings.stream().mapToInt(Finding::points).sum());
        boolean approved = score < REJECT_FROM_SCORE;
        String reason = findings.isEmpty()
                ? "No risk found"
                : findings.stream().map(Finding::reason).collect(Collectors.joining("; "));

        decisions.save(new FraudDecision(transfer.transferId(), transfer.senderId(),
                transfer.amountPaise(), score, approved, reason));
        outbox.publish(Topics.FRAUD_EVENTS, transfer.transferId(),
                new TransferReviewed(transfer.transferId(), approved, score, reason));
    }

    /** Small transfers skip the review, but they still teach us what is normal for the sender. */
    @Transactional
    public void learnFrom(TransferCompleted transfer) {
        velocity.record(transfer.senderId(), transfer.transferId());
        statsRepository.addTransfer(transfer.senderId(), transfer.amountPaise());
    }
}
