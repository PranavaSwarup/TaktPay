package com.taktpay.bank;

import java.util.UUID;

/** One charge or payout. This is both the API reply and the webhook body. */
record Operation(UUID id, String reference, Kind kind, long amountPaise, Status status, String failureReason) {

    enum Kind { CHARGE, PAYOUT }

    enum Status { PENDING, SUCCEEDED, FAILED }

    Operation finishedAs(Status result, String reason) {
        return new Operation(id, reference, kind, amountPaise, result, reason);
    }

    /** The last two digits of the amount let a demo or test choose what goes wrong. See {@link Mishap}. */
    boolean has(Mishap mishap) {
        return amountPaise % 100 == mishap.lastTwoDigits;
    }
}
