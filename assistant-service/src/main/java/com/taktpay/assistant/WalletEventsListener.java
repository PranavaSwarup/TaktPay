package com.taktpay.assistant;

import com.taktpay.assistant.Transaction.Direction;
import com.taktpay.assistant.Transaction.Kind;
import com.taktpay.common.events.Event;
import com.taktpay.common.events.Event.TopUpCredited;
import com.taktpay.common.events.Event.TransferCompleted;
import com.taktpay.common.events.Event.WithdrawalCaptured;
import com.taktpay.common.events.Topics;
import com.taktpay.common.inbox.Inbox;
import java.time.Instant;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Keeps this service's own copy of the history (a "read model", the idea behind CQRS). Questions are
 * answered from the copy, so a heavy question can never slow down payments. The price is that the copy can
 * be a moment behind.
 */
@Component
class WalletEventsListener {

    private final Inbox inbox;
    private final TransactionRepository transactions;

    WalletEventsListener(Inbox inbox, TransactionRepository transactions) {
        this.inbox = inbox;
        this.transactions = transactions;
    }

    @KafkaListener(topics = Topics.WALLET_EVENTS)
    void onMessage(String message) {
        inbox.handleOnce(message, this::record);
    }

    private void record(Event event) {
        switch (event) {
            case TransferCompleted e -> {
                transactions.save(new Transaction(e.senderId(), Kind.TRANSFER, Direction.OUT,
                        e.receiverHandle(), e.amountPaise(), e.note(), e.completedAt()));
                transactions.save(new Transaction(e.receiverId(), Kind.TRANSFER, Direction.IN,
                        e.senderHandle(), e.amountPaise(), e.note(), e.completedAt()));
            }
            case TopUpCredited e -> transactions.save(new Transaction(e.userId(), Kind.TOP_UP, Direction.IN,
                    null, e.amountPaise(), null, Instant.now()));
            case WithdrawalCaptured e -> transactions.save(new Transaction(e.userId(), Kind.WITHDRAWAL,
                    Direction.OUT, null, e.amountPaise(), null, Instant.now()));
            default -> { } // failed and in-between steps moved no money in the end, WithdrawalReleased included
        }
    }
}
