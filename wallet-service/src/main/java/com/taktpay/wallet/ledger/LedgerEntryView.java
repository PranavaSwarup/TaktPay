package com.taktpay.wallet.ledger;

import java.time.Instant;

/** What a user sees in their statement. */
public record LedgerEntryView(Long id, LedgerKind kind, long amountPaise, Long balanceAfterPaise,
                              Instant createdAt) {}
