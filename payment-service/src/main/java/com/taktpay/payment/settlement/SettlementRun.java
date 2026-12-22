package com.taktpay.payment.settlement;

import java.time.Instant;

/** The result of comparing one file. {@code differences} counts the problems first noticed in this file. */
public record SettlementRun(String batchId, Instant closedAt, int lines, int differences, Instant finishedAt) {}
