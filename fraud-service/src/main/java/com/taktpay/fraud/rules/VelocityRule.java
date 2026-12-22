package com.taktpay.fraud.rules;

import com.taktpay.common.events.Event.TransferReviewRequested;
import com.taktpay.fraud.VelocityCounter;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** People rarely make many payments in one minute. Scripts emptying an account do. */
@Component
class VelocityRule implements FraudRule {

    private static final int BUSY = 5;
    private static final int EXTREME = 15;

    private final VelocityCounter velocity;

    VelocityRule(VelocityCounter velocity) {
        this.velocity = velocity;
    }

    @Override
    public Optional<Finding> check(TransferReviewRequested transfer) {
        long recent = velocity.countLastMinute(transfer.senderId());
        if (recent > EXTREME) {
            return Optional.of(new Finding(80, "Too many transfers in one minute"));
        }
        if (recent > BUSY) {
            return Optional.of(new Finding(40, "Many transfers in one minute"));
        }
        return Optional.empty();
    }
}
