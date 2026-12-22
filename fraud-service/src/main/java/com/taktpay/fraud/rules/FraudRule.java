package com.taktpay.fraud.rules;

import com.taktpay.common.events.Event.TransferReviewRequested;
import java.util.Optional;

/**
 * One reason to be suspicious of a transfer. Spring collects every class that implements this, so adding a
 * rule means adding a class, without changing the code that runs them (the Strategy pattern).
 */
public interface FraudRule {

    /** Empty when this rule sees nothing wrong. */
    Optional<Finding> check(TransferReviewRequested transfer);

    /** @param points how much this adds to the risk score, 0 to 100 */
    record Finding(int points, String reason) {}
}
