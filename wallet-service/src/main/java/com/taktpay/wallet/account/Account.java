package com.taktpay.wallet.account;

import com.taktpay.common.web.ApiException;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/** A place money can be: a user's wallet, or one of our two system accounts. */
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
    private long balancePaise;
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

    /** Adds the amount, or subtracts it when it is negative. Call only while holding the row lock. */
    public void apply(long amountPaise) {
        // addExact throws on overflow instead of silently wrapping around to a negative number.
        long newBalance = Math.addExact(balancePaise, amountPaise);
        if (newBalance < 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INSUFFICIENT_FUNDS",
                    "Not enough money in the wallet");
        }
        balancePaise = newBalance;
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

    public long getBalancePaise() {
        return balancePaise;
    }
}
