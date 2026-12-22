package com.taktpay.payment.settlement;

import java.time.Instant;
import java.util.UUID;

/** A payment on which we and the bank disagree. Amounts are null for the side that doesn't know the payment. */
public record Difference(UUID id, String batchId, UUID reference, Type type, Status status,
                         Long ourAmountPaise, Long bankAmountPaise, String note, Instant createdAt) {

    public enum Type {
        /** The bank moved the money, but we are still waiting to hear about it. */
        MISSED_WEBHOOK,
        /** We told the user it worked, and the bank took the money back later. */
        REVERSED_BY_BANK,
        WRONG_AMOUNT,
        /** We say it worked, but the bank's files don't mention it. */
        NOT_IN_FILE,
        /** The bank moved money for a payment that we don't have, or that failed on our side. */
        NOT_IN_OUR_RECORDS
    }

    public enum Status {
        /** Probably finished around the bank's midnight. The next file should have it. */
        WAITING_FOR_NEXT_FILE,
        /** Only a person may decide this. An alert is firing. */
        NEEDS_REVIEW,
        FIXED_AUTOMATICALLY,
        RESOLVED_BY_HAND
    }
}
