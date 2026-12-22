package com.taktpay.payment.withdrawal;

import java.util.UUID;

/** Sent inside this service only (not through Kafka): the money is held, so the bank must now pay it out. */
public record PayoutNeeded(UUID withdrawalId, long amountPaise) {}
