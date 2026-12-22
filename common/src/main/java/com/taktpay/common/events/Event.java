package com.taktpay.common.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Every message the services send each other. All amounts are in paise (1 rupee = 100 paise),
 * because floating point numbers cannot store money exactly.
 *
 * <p>The interface is sealed: the compiler knows this is the complete list of events.
 */
public sealed interface Event {

    // ---- user.events ----
    record UserRegistered(UUID userId, String handle, String fullName) implements Event {}

    // ---- wallet.events: transfers between users ----
    /** The sender's money is on hold and fraud-service must decide. */
    record TransferReviewRequested(UUID transferId, UUID senderId, UUID receiverId,
                                   long amountPaise) implements Event {}

    record TransferCompleted(UUID transferId, UUID senderId, String senderHandle,
                             UUID receiverId, String receiverHandle,
                             long amountPaise, String note, Instant completedAt) implements Event {}

    /** The transfer was refused and any held money is back with the sender. */
    record TransferRejected(UUID transferId, UUID senderId, String receiverHandle,
                            long amountPaise, String reason) implements Event {}

    // ---- wallet.events: money entering and leaving through the bank ----
    record TopUpCredited(UUID topUpId, UUID userId, long amountPaise) implements Event {}

    record WithdrawalHeld(UUID withdrawalId, UUID userId, long amountPaise) implements Event {}

    record WithdrawalHoldRejected(UUID withdrawalId, UUID userId, long amountPaise,
                                  String reason) implements Event {}

    record WithdrawalCaptured(UUID withdrawalId, UUID userId, long amountPaise) implements Event {}

    record WithdrawalReleased(UUID withdrawalId, UUID userId, long amountPaise,
                              String reason) implements Event {}

    // ---- fraud.events ----
    record TransferReviewed(UUID transferId, boolean approved, int riskScore,
                            String reason) implements Event {}

    // ---- payment.events ----
    record TopUpSucceeded(UUID topUpId, UUID userId, long amountPaise) implements Event {}

    record WithdrawalRequested(UUID withdrawalId, UUID userId, long amountPaise) implements Event {}

    record WithdrawalPayoutSucceeded(UUID withdrawalId) implements Event {}

    record WithdrawalPayoutFailed(UUID withdrawalId, String reason) implements Event {}
}
