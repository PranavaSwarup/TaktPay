package com.taktpay.payment.withdrawal;

import com.taktpay.common.events.Event.WithdrawalPayoutFailed;
import com.taktpay.common.events.Event.WithdrawalPayoutSucceeded;
import com.taktpay.common.events.Event.WithdrawalRequested;
import com.taktpay.common.events.Topics;
import com.taktpay.common.outbox.Outbox;
import com.taktpay.common.web.ApiException;
import com.taktpay.payment.IdempotencyKeys;
import com.taktpay.payment.bank.BankOperation;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs the withdrawal saga. Each method is one step: lock the row, move the state, and save the event that
 * starts the next step, all in one transaction. After a crash the saga continues from the last saved step.
 */
@Service
public class WithdrawalService {

    private static final Logger log = LoggerFactory.getLogger(WithdrawalService.class);

    private final WithdrawalRepository withdrawals;
    private final Outbox outbox;
    private final ApplicationEventPublisher localEvents;

    WithdrawalService(WithdrawalRepository withdrawals, Outbox outbox, ApplicationEventPublisher localEvents) {
        this.withdrawals = withdrawals;
        this.outbox = outbox;
        this.localEvents = localEvents;
    }

    /** Step 1: remember the request and ask the wallet to hold the money. */
    @Transactional
    public Withdrawal start(UUID userId, String idempotencyKey, long amountPaise) {
        IdempotencyKeys.requireUsable(idempotencyKey);
        boolean isNew = withdrawals.insertIfNew(UUID.randomUUID(), userId, idempotencyKey, amountPaise) == 1;
        Withdrawal withdrawal = withdrawals.findByUserIdAndIdempotencyKey(userId, idempotencyKey).orElseThrow();
        IdempotencyKeys.requireSameAmount(withdrawal.getAmountPaise(), amountPaise);
        if (isNew) {
            outbox.publish(Topics.PAYMENT_EVENTS, withdrawal.getId(),
                    new WithdrawalRequested(withdrawal.getId(), userId, amountPaise));
        }
        return withdrawal;
    }

    /** Step 2: the money is safe on hold, so the bank may pay it out. */
    @Transactional
    public void onMoneyHeld(UUID id) {
        Withdrawal withdrawal = lock(id);
        withdrawal.moneyHeld();
        localEvents.publishEvent(new PayoutNeeded(id, withdrawal.getAmountPaise())); // BankCaller, after commit
    }

    /** Step 2, unhappy: usually not enough balance. Nothing was moved, so there is nothing to undo. */
    @Transactional
    public void onHoldRefused(UUID id, String reason) {
        lock(id).holdRefused(reason);
    }

    /** Step 3: tell the wallet to finish, or to compensate by giving the money back. */
    @Transactional
    public void applyBankResult(BankOperation result) {
        Withdrawal withdrawal = lock(result.reference());
        if (withdrawal.getStatus() != Withdrawal.Status.PAYOUT_PENDING) {
            log.info("Ignoring repeated bank result for withdrawal {}", withdrawal.getId());
            return;
        }
        if (result.status() == BankOperation.Status.SUCCEEDED) {
            withdrawal.bankPaid();
            outbox.publish(Topics.PAYMENT_EVENTS, withdrawal.getId(),
                    new WithdrawalPayoutSucceeded(withdrawal.getId()));
        } else {
            withdrawal.bankRefused(result.failureReason());
            outbox.publish(Topics.PAYMENT_EVENTS, withdrawal.getId(),
                    new WithdrawalPayoutFailed(withdrawal.getId(), result.failureReason()));
        }
    }

    /** Step 4, happy end. */
    @Transactional
    public void onHoldCaptured(UUID id) {
        lock(id).holdCaptured();
    }

    /** Step 4, unhappy end: the user has the money back. */
    @Transactional
    public void onHoldReleased(UUID id) {
        lock(id).holdReleased();
    }

    @Transactional(readOnly = true)
    public Withdrawal get(UUID userId, UUID id) {
        return withdrawals.findByIdAndUserId(id, userId).orElseThrow(WithdrawalService::notFound);
    }

    public List<Withdrawal> findWaitingSince(Instant cutoff) {
        return withdrawals.findTop50ByStatusAndUpdatedAtBeforeOrderByUpdatedAt(
                Withdrawal.Status.PAYOUT_PENDING, cutoff);
    }

    private Withdrawal lock(UUID id) {
        return withdrawals.findAndLock(id).orElseThrow(WithdrawalService::notFound);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "WITHDRAWAL_NOT_FOUND", "No such withdrawal");
    }
}
