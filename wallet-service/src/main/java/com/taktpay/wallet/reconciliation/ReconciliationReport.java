package com.taktpay.wallet.reconciliation;

import java.time.Instant;

/**
 * @param ledgerSumPaise     sum of every entry ever written; must be 0
 * @param mismatchedAccounts wallets and shards whose stored balance differs from the sum of their entries; must be 0
 * @param holdsDriftPaise    money in HOLDS minus what open transfers and withdrawals explain; must be 0
 */
public record ReconciliationReport(boolean ok, long ledgerSumPaise, long mismatchedAccounts, long holdsDriftPaise,
                                   Instant checkedAt) {}
