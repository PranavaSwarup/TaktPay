package com.taktpay.notification;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Event.TopUpCredited;
import com.taktpay.common.events.Event.TransferCompleted;
import com.taktpay.common.events.Event.TransferRejected;
import com.taktpay.common.events.Event.UserRegistered;
import com.taktpay.common.events.Event.WithdrawalCaptured;
import com.taktpay.common.events.Event.WithdrawalReleased;
import com.taktpay.common.events.Topics;
import com.taktpay.common.inbox.Inbox;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Turns events into messages for people. The other services don't know this one exists, so payments keep
 * working while it is down, and it catches up from Kafka when it returns.
 */
@Component
class NotificationListener {

    private final Inbox inbox;
    private final NotificationRepository notifications;

    NotificationListener(Inbox inbox, NotificationRepository notifications) {
        this.inbox = inbox;
        this.notifications = notifications;
    }

    @KafkaListener(topics = {Topics.USER_EVENTS, Topics.WALLET_EVENTS})
    void onMessage(String message) {
        inbox.handleOnce(message, this::notifyPeople);
    }

    private void notifyPeople(Event event) {
        switch (event) {
            case UserRegistered e -> send(e.userId(), "Welcome to TaktPay",
                    "Hi " + e.fullName() + ", your wallet is ready. Your handle is @" + e.handle() + ".");
            case TransferCompleted e -> {
                String amount = Rupees.format(e.amountPaise());
                send(e.senderId(), "Money sent", "You sent " + amount + " to @" + e.receiverHandle() + ".");
                send(e.receiverId(), "Money received",
                        "You received " + amount + " from @" + e.senderHandle() + ".");
            }
            case TransferRejected e -> send(e.senderId(), "Transfer refused",
                    "Your transfer of " + Rupees.format(e.amountPaise()) + " to @" + e.receiverHandle()
                            + " was refused, and the money is in your wallet. Reason: " + e.reason() + ".");
            case TopUpCredited e -> send(e.userId(), "Money added",
                    Rupees.format(e.amountPaise()) + " was added to your wallet.");
            case WithdrawalCaptured e -> send(e.userId(), "Withdrawal complete",
                    Rupees.format(e.amountPaise()) + " is now in your bank account.");
            case WithdrawalReleased e -> send(e.userId(), "Withdrawal failed",
                    Rupees.format(e.amountPaise()) + " is back in your wallet. Reason: " + e.reason() + ".");
            default -> { } // in-between steps that people don't need to hear about
        }
    }

    private void send(UUID userId, String title, String body) {
        notifications.save(new Notification(userId, title, body));
    }
}
