package com.taktpay.fraud.rules;

import com.taktpay.common.events.Event.TransferReviewRequested;
import com.taktpay.fraud.SenderStatsRepository;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** A stolen account often sends far more than its owner ever does. */
@Component
class UnusualAmountRule implements FraudRule {

    /** With fewer transfers than this, the average says little about what is normal. */
    private static final int MIN_HISTORY = 5;
    private static final int TIMES_AVERAGE = 10;

    private final SenderStatsRepository statsRepository;

    UnusualAmountRule(SenderStatsRepository statsRepository) {
        this.statsRepository = statsRepository;
    }

    @Override
    public Optional<Finding> check(TransferReviewRequested transfer) {
        return statsRepository.findById(transfer.senderId())
                .filter(stats -> stats.getTransferCount() >= MIN_HISTORY)
                .filter(stats -> transfer.amountPaise() > stats.averagePaise() * TIMES_AVERAGE)
                .map(stats -> new Finding(35, "Much larger than this sender's usual transfers"));
    }
}
