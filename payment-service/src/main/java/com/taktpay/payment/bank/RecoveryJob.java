package com.taktpay.payment.bank;

import com.taktpay.payment.topup.TopUpService;
import com.taktpay.payment.withdrawal.WithdrawalService;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Finds payments that have waited too long for the bank and asks the bank what happened. It covers a crash
 * before our call to the bank, a call that timed out, and a webhook that never arrived.
 */
@Component
public class RecoveryJob {

    private static final Logger log = LoggerFactory.getLogger(RecoveryJob.class);

    private final TopUpService topUps;
    private final WithdrawalService withdrawals;
    private final BankClient bank;
    private final BankResultHandler resultHandler;
    private final Duration stuckAfter;

    RecoveryJob(TopUpService topUps, WithdrawalService withdrawals, BankClient bank,
                BankResultHandler resultHandler, @Value("${taktpay.recovery.stuck-after}") Duration stuckAfter) {
        this.topUps = topUps;
        this.withdrawals = withdrawals;
        this.bank = bank;
        this.resultHandler = resultHandler;
        this.stuckAfter = stuckAfter;
    }

    @Scheduled(fixedDelayString = "${taktpay.recovery.check-every}")
    public void recoverStuckPayments() {
        if (bank.isCircuitOpen()) {
            return; // the payments stay in the database, so waiting loses nothing
        }
        Instant cutoff = Instant.now().minus(stuckAfter);
        topUps.findWaitingSince(cutoff).forEach(topUp ->
                recover(topUp.getId(), () -> bank.createCharge(topUp.getId(), topUp.getAmountPaise())));
        withdrawals.findWaitingSince(cutoff).forEach(withdrawal ->
                recover(withdrawal.getId(),
                        () -> bank.createPayout(withdrawal.getId(), withdrawal.getAmountPaise())));
    }

    private void recover(UUID reference, Supplier<BankOperation> createAgain) {
        try {
            BankOperation operation = bank.find(reference).orElseGet(createAgain);
            log.info("Recovering {}: the bank says {}", reference, operation.status());
            resultHandler.handle(operation);
        } catch (RuntimeException e) {
            // One broken payment must not stop the others. This one is tried again next time.
            log.warn("Could not recover {}: {}", reference, e.getMessage());
        }
    }
}
