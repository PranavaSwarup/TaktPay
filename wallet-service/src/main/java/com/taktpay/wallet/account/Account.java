package com.taktpay.wallet.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A place money can be: a user's wallet, a shard of a busy wallet, or one of our two system accounts. */
@Entity
@Table(name = "accounts")
public class Account {

    /** The outside world. Top-ups come from here and withdrawals go to here. */
    public static final UUID BANK = UUID.fromString("00000000-0000-0000-0000-000000000001");
    /** Money that is on its way: under fraud review, or waiting for a bank payout. */
    public static final UUID HOLDS = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Id
    private UUID id;
    @Enumerated(EnumType.STRING)
    private AccountType type;
    private UUID userId;
    private String handle;
    /** Read only here. {@code Ledger} changes it with SQL, together with the ledger entries. */
    @Column(updatable = false)
    private long balancePaise;
    /** 0 for a normal wallet. {@code WalletShards} explains the others. */
    @Column(updatable = false)
    private int shardCount;
    private Instant createdAt;

    protected Account() {
    }

    public static Account forUser(UUID userId, String handle) {
        Account account = new Account();
        account.id = UUID.randomUUID();
        account.type = AccountType.USER;
        account.userId = userId;
        account.handle = handle;
        account.createdAt = Instant.now();
        return account;
    }

    public static boolean isSystem(UUID accountId) {
        return accountId.equals(BANK) || accountId.equals(HOLDS);
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getHandle() {
        return handle;
    }

    /** Without the money in shards. For what the user owns, ask {@code WalletShards.totalBalance}. */
    public long getBalancePaise() {
        return balancePaise;
    }

    public int getShardCount() {
        return shardCount;
    }
}
