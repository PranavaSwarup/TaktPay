package com.taktpay.payment.withdrawal;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Event.WithdrawalCaptured;
import com.taktpay.common.events.Event.WithdrawalHeld;
import com.taktpay.common.events.Event.WithdrawalHoldRejected;
import com.taktpay.common.events.Event.WithdrawalReleased;
import com.taktpay.common.events.Topics;
import com.taktpay.common.inbox.Inbox;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** The wallet's answers move the saga to its next step. */
@Component
class WalletEventListener {

    private final Inbox inbox;
    private final WithdrawalService withdrawals;

    WalletEventListener(Inbox inbox, WithdrawalService withdrawals) {
        this.inbox = inbox;
        this.withdrawals = withdrawals;
    }

    @KafkaListener(topics = Topics.WALLET_EVENTS)
    void onMessage(String message) {
        inbox.handleOnce(message, this::handle);
    }

    private void handle(Event event) {
        switch (event) {
            case WithdrawalHeld held -> withdrawals.onMoneyHeld(held.withdrawalId());
            case WithdrawalHoldRejected refused ->
                    withdrawals.onHoldRefused(refused.withdrawalId(), refused.reason());
            case WithdrawalCaptured captured -> withdrawals.onHoldCaptured(captured.withdrawalId());
            case WithdrawalReleased released -> withdrawals.onHoldReleased(released.withdrawalId());
            default -> { /* transfers and top-ups don't concern this saga */ }
        }
    }
}
