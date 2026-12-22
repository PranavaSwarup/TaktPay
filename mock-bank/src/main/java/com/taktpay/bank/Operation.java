package com.taktpay.bank;

import java.util.UUID;

/** One charge or payout. This is both the API reply and the webhook body. */
record Operation(UUID id, String reference, Kind kind, Status status, String failureReason) {

    enum Kind { CHARGE, PAYOUT }

    enum Status { PENDING, SUCCEEDED, FAILED }

    Operation finishedAs(Status result, String reason) {
        return new Operation(id, reference, kind, result, reason);
    }
}
