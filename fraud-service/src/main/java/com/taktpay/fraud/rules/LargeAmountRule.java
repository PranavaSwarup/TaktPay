package com.taktpay.fraud.rules;

import com.taktpay.common.events.Event.TransferReviewRequested;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The more money a transfer moves, the more a mistake costs. */
@Component
class LargeAmountRule implements FraudRule {

    private static final long LIMIT_PAISE = 1_00_000_00L;     // ₹1,00,000
    private static final long SUSPICIOUS_PAISE = 50_000_00L;  // ₹50,000

    @Override
    public Optional<Finding> check(TransferReviewRequested transfer) {
        if (transfer.amountPaise() > LIMIT_PAISE) {
            return Optional.of(new Finding(100, "Amount is above the limit of ₹1,00,000"));
        }
        if (transfer.amountPaise() > SUSPICIOUS_PAISE) {
            return Optional.of(new Finding(40, "Large amount"));
        }
        return Optional.empty();
    }
}
