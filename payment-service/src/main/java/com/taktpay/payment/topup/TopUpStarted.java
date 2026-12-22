package com.taktpay.payment.topup;

import java.util.UUID;

/** Sent inside this service only (not through Kafka): the bank must now charge the user. */
public record TopUpStarted(UUID topUpId, long amountPaise) {}
