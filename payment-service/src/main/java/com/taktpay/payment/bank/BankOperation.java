package com.taktpay.payment.bank;

import java.util.UUID;

/**
 * What the bank tells us about one charge or payout. It has the same shape in replies and webhooks.
 *
 * @param reference our own id for the top-up or withdrawal
 */
public record BankOperation(String id, UUID reference, Kind kind, Status status, String failureReason) {

    /** CHARGE brings money in (top-up). PAYOUT sends money out (withdrawal). */
    public enum Kind { CHARGE, PAYOUT }

    public enum Status { PENDING, SUCCEEDED, FAILED }
}
