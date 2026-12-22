package com.taktpay.wallet.events;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Topics;
import com.taktpay.common.inbox.Inbox;
import com.taktpay.common.outbox.Outbox;
import com.taktpay.wallet.account.Account;
import com.taktpay.wallet.account.AccountRepository;
import com.taktpay.wallet.ledger.Ledger;
import com.taktpay.wallet.ledger.LedgerKind;
import com.taktpay.wallet.transfer.TransferService;
import com.taktpay.wallet.withdrawal.WithdrawalService;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Everything wallet-service does because another service said something. */
@Component
public class WalletEventListener {

    private final Inbox inbox;
    private final Outbox outbox;
    private final AccountRepository accounts;
    private final Ledger ledger;
    private final TransferService transfers;
    private final WithdrawalService withdrawals;

    WalletEventListener(Inbox inbox, Outbox outbox, AccountRepository accounts, Ledger ledger,
                        TransferService transfers, WithdrawalService withdrawals) {
        this.inbox = inbox;
        this.outbox = outbox;
        this.accounts = accounts;
        this.ledger = ledger;
        this.transfers = transfers;
        this.withdrawals = withdrawals;
    }

    @KafkaListener(topics = {Topics.USER_EVENTS, Topics.PAYMENT_EVENTS, Topics.FRAUD_EVENTS})
    public void onMessage(String message) {
        inbox.handleOnce(message, this::handle);
    }

    private void handle(Event event) {
        switch (event) {
            case Event.UserRegistered e -> accounts.save(Account.forUser(e.userId(), e.handle()));
            case Event.TopUpSucceeded e -> creditTopUp(e);
            case Event.TransferReviewed e -> transfers.applyReview(e);
            case Event.WithdrawalRequested e -> withdrawals.hold(e);
            case Event.WithdrawalPayoutSucceeded e -> withdrawals.capture(e.withdrawalId());
            case Event.WithdrawalPayoutFailed e -> withdrawals.release(e.withdrawalId(), e.reason());
            default -> { } // not our business
        }
    }

    private void creditTopUp(Event.TopUpSucceeded topUp) {
        // If this throws because the account isn't there yet, Kafka delivers the event again later.
        UUID accountId = accounts.findIdByUserId(topUp.userId()).orElseThrow();
        ledger.move(LedgerKind.TOP_UP, topUp.topUpId(), Account.BANK, accountId, topUp.amountPaise());
        outbox.publish(Topics.WALLET_EVENTS, topUp.topUpId(),
                new Event.TopUpCredited(topUp.topUpId(), topUp.userId(), topUp.amountPaise()));
    }
}
