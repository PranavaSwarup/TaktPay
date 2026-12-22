package com.taktpay.payment;

import com.taktpay.common.web.ApiException;
import org.springframework.http.HttpStatus;

/**
 * Checks for the Idempotency-Key header. The client makes up one key per payment. If its network drops and it
 * sends the request again with the same key, it gets the first payment back instead of paying twice.
 */
public final class IdempotencyKeys {

    private IdempotencyKeys() {
    }

    public static void requireUsable(String key) {
        if (key.isBlank() || key.length() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must have 1 to 100 characters");
        }
    }

    /** The same key for a different amount is a bug in the client, so refuse it instead of guessing. */
    public static void requireSameAmount(long originalPaise, long requestedPaise) {
        if (originalPaise != requestedPaise) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used for a different request");
        }
    }
}
