package com.taktpay.wallet.withdrawal;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Topics;
import com.taktpay.common.outbox.Outbox;
import com.taktpay.wallet.account.Account;
import com.taktpay.wallet.account.AccountRepository;
import com.taktpay.wallet.ledger.Ledger;
import com.taktpay.wallet.ledger.LedgerKind;
import com.taktpay.wallet.shard.WalletShards;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The wallet's part of the withdrawal saga. payment-service leads: it asks for a hold, talks to the bank,
 * and then asks us to capture the money (it left) or release it (the payout failed).
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class WithdrawalService {

    private final AccountRepository accounts;
    private final WithdrawalHoldRepository holds;
    private final Ledger ledger;
    private final Outbox outbox;
    private final WalletShards shards;

    WithdrawalService(AccountRepository accounts, WithdrawalHoldRepository holds, Ledger ledger, Outbox outbox,
                      WalletShards shards) {
        this.accounts = accounts;
        this.holds = holds;
        this.ledger = ledger;
        this.outbox = outbox;
        this.shards = shards;
    }

    /** Saga step 1. */
    public void hold(Event.WithdrawalRequested request) {
        UUID id = request.withdrawalId();
        shards.sweepWalletOf(request.userId()); // does nothing for a normal wallet
        // Lock first and check after, so the balance can't change between the check and the movement.
        Account account = accounts.lockByUserId(request.userId()).orElse(null);
        if (account == null || account.getBalancePaise() < request.amountPaise()) {
            // Not an exception: "no" is a normal answer, and payment-service is waiting to hear it.
            outbox.publish(Topics.WALLET_EVENTS, id, new Event.WithdrawalHoldRejected(
                    id, request.userId(), request.amountPaise(), "Not enough money in the wallet"));
            return;
        }
        holds.save(new WithdrawalHold(id, request.userId(), request.amountPaise()));
        ledger.move(LedgerKind.WITHDRAWAL_HOLD, id, account.getId(), Account.HOLDS, request.amountPaise());
        outbox.publish(Topics.WALLET_EVENTS, id,
                new Event.WithdrawalHeld(id, request.userId(), request.amountPaise()));
    }

    /** Saga step 2, success: the bank paid the user, so the held money has left TaktPay. */
    public void capture(UUID withdrawalId) {
        WithdrawalHold hold = holds.lockById(withdrawalId).orElseThrow();
        hold.finish(HoldStatus.CAPTURED);
        ledger.move(LedgerKind.WITHDRAWAL_CAPTURE, withdrawalId, Account.HOLDS, Account.BANK, hold.getAmountPaise());
        outbox.publish(Topics.WALLET_EVENTS, withdrawalId,
                new Event.WithdrawalCaptured(withdrawalId, hold.getUserId(), hold.getAmountPaise()));
    }

    /** Saga step 2, failure: the compensation that undoes step 1. */
    public void release(UUID withdrawalId, String reason) {
        WithdrawalHold hold = holds.lockById(withdrawalId).orElseThrow();
        hold.finish(HoldStatus.RELEASED);
        UUID accountId = accounts.findIdByUserId(hold.getUserId()).orElseThrow();
        ledger.move(LedgerKind.WITHDRAWAL_REFUND, withdrawalId, Account.HOLDS, accountId, hold.getAmountPaise());
        outbox.publish(Topics.WALLET_EVENTS, withdrawalId,
                new Event.WithdrawalReleased(withdrawalId, hold.getUserId(), hold.getAmountPaise(), reason));
    }
}
