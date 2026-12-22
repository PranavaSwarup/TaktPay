package com.taktpay.wallet.ledger;

/** Why money moved. */
public enum LedgerKind {
    TOP_UP,              // bank to user
    TRANSFER,            // user to user
    TRANSFER_HOLD,       // sender to holds, while fraud-service decides
    TRANSFER_RELEASE,    // holds to receiver, approved
    TRANSFER_REFUND,     // holds back to sender, rejected
    WITHDRAWAL_HOLD,     // user to holds, while the bank pays out
    WITHDRAWAL_CAPTURE,  // holds to bank, paid out
    WITHDRAWAL_REFUND,   // holds back to user, payout failed
    SHARD_SWEEP          // shard to its main wallet, see WalletShards
}
