package com.taktpay.payment.bank;

import com.taktpay.payment.topup.TopUpStarted;
import com.taktpay.payment.withdrawal.PayoutNeeded;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClientException;

/**
 * Starts charges and payouts at the bank.
 *
 * <p>{@code @TransactionalEventListener} waits until our row is committed. So the row always exists before
 * the bank can send a webhook about it. {@code @Async} moves the call to another thread, so a slow bank never
 * keeps one of our few database connections busy.
 *
 * <p>If the call fails, or we crash before making it, the row stays waiting and {@link RecoveryJob} retries.
 */
@Component
class BankCaller {

    private static final Logger log = LoggerFactory.getLogger(BankCaller.class);

    private final BankClient bank;

    BankCaller(BankClient bank) {
        this.bank = bank;
    }

    @Async
    @TransactionalEventListener
    public void on(TopUpStarted event) {
        callBank(event.topUpId(), () -> bank.createCharge(event.topUpId(), event.amountPaise()));
    }

    @Async
    @TransactionalEventListener
    public void on(PayoutNeeded event) {
        callBank(event.withdrawalId(), () -> bank.createPayout(event.withdrawalId(), event.amountPaise()));
    }

    private void callBank(UUID reference, Runnable call) {
        try {
            call.run();
        } catch (RestClientException | CallNotPermittedException e) {
            log.warn("Bank call for {} failed, the recovery job will retry it: {}", reference, e.getMessage());
        }
    }
}
