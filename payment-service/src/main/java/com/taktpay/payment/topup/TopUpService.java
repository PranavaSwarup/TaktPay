package com.taktpay.payment.topup;

import com.taktpay.common.events.Event.TopUpSucceeded;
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

@Service
public class TopUpService {

    private static final Logger log = LoggerFactory.getLogger(TopUpService.class);

    private final TopUpRepository topUps;
    private final Outbox outbox;
    private final ApplicationEventPublisher localEvents;

    TopUpService(TopUpRepository topUps, Outbox outbox, ApplicationEventPublisher localEvents) {
        this.topUps = topUps;
        this.outbox = outbox;
        this.localEvents = localEvents;
    }

    @Transactional
    public TopUp start(UUID userId, String idempotencyKey, long amountPaise) {
        IdempotencyKeys.requireUsable(idempotencyKey);
        boolean isNew = topUps.insertIfNew(UUID.randomUUID(), userId, idempotencyKey, amountPaise) == 1;
        TopUp topUp = topUps.findByUserIdAndIdempotencyKey(userId, idempotencyKey).orElseThrow();
        IdempotencyKeys.requireSameAmount(topUp.getAmountPaise(), amountPaise);
        if (isNew) {
            localEvents.publishEvent(new TopUpStarted(topUp.getId(), amountPaise)); // BankCaller, after commit
        }
        return topUp;
    }

    @Transactional(readOnly = true)
    public TopUp get(UUID userId, UUID id) {
        return topUps.findByIdAndUserId(id, userId).orElseThrow(TopUpService::notFound);
    }

    /** The wallet is only credited after the bank confirms, never when the user asks. */
    @Transactional
    public void applyBankResult(BankOperation result) {
        TopUp topUp = topUps.findAndLock(result.reference()).orElseThrow(TopUpService::notFound);
        if (!topUp.isPending()) {
            log.info("Ignoring repeated bank result for top-up {}", topUp.getId());
            return;
        }
        if (result.status() == BankOperation.Status.SUCCEEDED) {
            topUp.succeed();
            outbox.publish(Topics.PAYMENT_EVENTS, topUp.getId(),
                    new TopUpSucceeded(topUp.getId(), topUp.getUserId(), topUp.getAmountPaise()));
        } else {
            topUp.fail(result.failureReason());
        }
    }

    public List<TopUp> findWaitingSince(Instant cutoff) {
        return topUps.findTop50ByStatusAndUpdatedAtBeforeOrderByUpdatedAt(TopUp.Status.PENDING, cutoff);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "TOPUP_NOT_FOUND", "No such top-up");
    }
}
