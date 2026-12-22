package com.taktpay.fraud;

import com.taktpay.common.events.Event.TransferCompleted;
import com.taktpay.common.events.Event.TransferReviewRequested;
import com.taktpay.common.events.Topics;
import com.taktpay.common.inbox.Inbox;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
class WalletEventsListener {

    private final Inbox inbox;
    private final FraudService fraudService;

    WalletEventsListener(Inbox inbox, FraudService fraudService) {
        this.inbox = inbox;
        this.fraudService = fraudService;
    }

    @KafkaListener(topics = Topics.WALLET_EVENTS)
    void onMessage(String message) {
        inbox.handleOnce(message, event -> {
            switch (event) {
                case TransferReviewRequested requested -> fraudService.review(requested);
                case TransferCompleted completed -> fraudService.learnFrom(completed);
                default -> { } // other wallet events don't matter here
            }
        });
    }
}
