package com.taktpay.wallet.transfer;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Topics;
import com.taktpay.common.outbox.Outbox;
import com.taktpay.common.web.ApiException;
import com.taktpay.wallet.account.Account;
import com.taktpay.wallet.account.AccountRepository;
import com.taktpay.wallet.ledger.Ledger;
import com.taktpay.wallet.ledger.LedgerKind;
import com.taktpay.wallet.shard.WalletShards;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends money from one user to another.
 *
 * <pre>
 * small amount: sender ---------------------> receiver     one database transaction, done
 * large amount: sender --> HOLDS --(approved)--> receiver  the fraud check decides in between
 *                               --(rejected)--> sender
 * </pre>
 */
@Service
public class TransferService {

    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final Ledger ledger;
    private final Outbox outbox;
    private final WalletShards shards;
    private final TransactionTemplate transaction;
    private final MeterRegistry metrics;
    private final long reviewThresholdPaise;
    private final Duration reviewTimeout;

    TransferService(AccountRepository accounts, TransferRepository transfers, Ledger ledger, Outbox outbox,
                    WalletShards shards, TransactionTemplate transaction, MeterRegistry metrics,
                    @Value("${taktpay.review-threshold-paise}") long reviewThresholdPaise,
                    @Value("${taktpay.review-timeout}") Duration reviewTimeout) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.ledger = ledger;
        this.outbox = outbox;
        this.shards = shards;
        this.transaction = transaction;
        this.metrics = metrics;
        this.reviewThresholdPaise = reviewThresholdPaise;
        this.reviewTimeout = reviewTimeout;
    }

    /**
     * Sends money once per idempotency key, however often the client retries.
     *
     * <p>A phone that loses its connection can't know whether the payment went through, so it asks again
     * with the same key. We find the first transfer and return it instead of paying twice.
     */
    public Transfer send(UUID senderId, String toHandle, long amountPaise, String note, String idempotencyKey) {
        Optional<Transfer> earlier = transfers.findBySenderIdAndIdempotencyKey(senderId, idempotencyKey);
        if (earlier.isPresent()) {
            return sameRequestOrThrow(earlier.get(), toHandle, amountPaise, note);
        }
        try {
            return createAndSweepIfNeeded(senderId, toHandle, amountPaise, note, idempotencyKey);
        } catch (DataIntegrityViolationException e) {
            // Two requests with the same key arrived together and both passed the check above. The unique
            // constraint let only one in. This one lost, was rolled back, and returns the winner's transfer.
            return transfers.findBySenderIdAndIdempotencyKey(senderId, idempotencyKey)
                    .map(winner -> sameRequestOrThrow(winner, toHandle, amountPaise, note))
                    .orElseThrow(() -> e);
        }
    }

    /** A split wallet can be short although its shards have enough. Then we collect that money and try once more. */
    private Transfer createAndSweepIfNeeded(UUID senderId, String toHandle, long amountPaise, String note,
                                            String idempotencyKey) {
        try {
            return transaction.execute(tx -> create(senderId, toHandle, amountPaise, note, idempotencyKey));
        } catch (ApiException e) {
            if (e.getCode().equals("INSUFFICIENT_FUNDS") && shards.sweepWalletOf(senderId)) {
                return transaction.execute(tx -> create(senderId, toHandle, amountPaise, note, idempotencyKey));
            }
            throw e;
        }
    }

    private Transfer create(UUID senderId, String toHandle, long amountPaise, String note, String idempotencyKey) {
        // These two reads don't lock. Handles and ids never change, and Ledger locks the balances itself.
        Account sender = accounts.findByUserId(senderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "WALLET_NOT_READY",
                        "Your wallet is still being opened. Try again in a moment."));
        Account receiver = accounts.findByHandle(toHandle)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RECEIVER_NOT_FOUND",
                        "There is no user called " + toHandle));
        if (sender.getId().equals(receiver.getId())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "SELF_TRANSFER",
                    "You can't send money to yourself");
        }

        boolean needsReview = amountPaise >= reviewThresholdPaise;
        TransferStatus status = needsReview ? TransferStatus.PENDING_REVIEW : TransferStatus.COMPLETED;
        // saveAndFlush inserts right now, so a duplicate key fails before any money moves.
        Transfer transfer = transfers.saveAndFlush(
                new Transfer(sender, receiver, amountPaise, note, status, idempotencyKey));

        if (needsReview) {
            ledger.move(LedgerKind.TRANSFER_HOLD, transfer.getId(), sender.getId(), Account.HOLDS, amountPaise);
            outbox.publish(Topics.WALLET_EVENTS, transfer.getId(), new Event.TransferReviewRequested(
                    transfer.getId(), senderId, receiver.getUserId(), amountPaise));
        } else {
            UUID creditedId = shards.accountToCredit(receiver, transfer.getId());
            ledger.move(LedgerKind.TRANSFER, transfer.getId(), sender.getId(), creditedId, amountPaise);
            announceCompleted(transfer);
        }
        return transfer;
    }

    /** Finishes a transfer that was waiting for the fraud check. */
    @Transactional
    public void applyReview(Event.TransferReviewed review) {
        Transfer transfer = transfers.lockById(review.transferId()).orElseThrow();
        if (transfer.getStatus() != TransferStatus.PENDING_REVIEW) {
            return; // the timeout job was faster, and the money is already back
        }
        if (review.approved()) {
            approve(transfer);
        } else {
            refund(transfer, review.reason());
        }
    }

    public List<UUID> findOverdueReviews() {
        return transfers.findIdsWaitingSince(Instant.now().minus(reviewTimeout));
    }

    /** Gives the money back when fraud-service never answered. Nobody's money may be stuck forever. */
    @Transactional
    public void expireReview(UUID transferId) {
        Transfer transfer = transfers.lockById(transferId).orElseThrow();
        if (transfer.getStatus() == TransferStatus.PENDING_REVIEW) {
            refund(transfer, "The security check took too long");
        }
    }

    private void approve(Transfer transfer) {
        ledger.move(LedgerKind.TRANSFER_RELEASE, transfer.getId(),
                Account.HOLDS, accountIdOf(transfer.getReceiverId()), transfer.getAmountPaise());
        transfer.complete();
        announceCompleted(transfer);
    }

    private void refund(Transfer transfer, String reason) {
        ledger.move(LedgerKind.TRANSFER_REFUND, transfer.getId(),
                Account.HOLDS, accountIdOf(transfer.getSenderId()), transfer.getAmountPaise());
        transfer.reject(reason);
        outbox.publish(Topics.WALLET_EVENTS, transfer.getId(), new Event.TransferRejected(
                transfer.getId(), transfer.getSenderId(), transfer.getReceiverHandle(),
                transfer.getAmountPaise(), reason));
        metrics.counter("taktpay.transfers", "status", "rejected").increment();
    }

    private void announceCompleted(Transfer transfer) {
        outbox.publish(Topics.WALLET_EVENTS, transfer.getId(), new Event.TransferCompleted(
                transfer.getId(), transfer.getSenderId(), transfer.getSenderHandle(),
                transfer.getReceiverId(), transfer.getReceiverHandle(),
                transfer.getAmountPaise(), transfer.getNote(), transfer.getUpdatedAt()));
        metrics.counter("taktpay.transfers", "status", "completed").increment();
    }

    public Transfer find(UUID id, UUID userId) {
        return transfers.findById(id)
                .filter(transfer -> transfer.involves(userId)) // don't reveal other people's transfers
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TRANSFER_NOT_FOUND", "Transfer not found"));
    }

    public List<Transfer> findLatest(UUID userId, int limit) {
        return transfers.findLatest(userId, limit);
    }

    private UUID accountIdOf(UUID userId) {
        return accounts.findIdByUserId(userId).orElseThrow();
    }

    private static Transfer sameRequestOrThrow(Transfer earlier, String toHandle, long amountPaise, String note) {
        if (!earlier.isSameRequest(toHandle, amountPaise, note)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used for a different transfer");
        }
        return earlier;
    }
}
