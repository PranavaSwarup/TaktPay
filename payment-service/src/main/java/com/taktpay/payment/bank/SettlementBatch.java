package com.taktpay.payment.bank;

import java.time.Instant;

/** @param closedAt money that moved before this moment should be in this file or an earlier one */
public record SettlementBatch(String id, Instant closedAt) {}
