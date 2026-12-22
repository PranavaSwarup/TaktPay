package com.taktpay.wallet.ledger;

import com.taktpay.common.web.ApiException;
import com.taktpay.wallet.account.Account;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The heart of TaktPay. Every rupee that moves, moves through {@link #move}.
 *
 * <p>Double-entry bookkeeping: money is never created or destroyed, it only goes from one account to
 * another. So each movement writes two entries, minus on one side and plus on the other, and the sum of
 * all entries in the whole system is always zero. If it isn't, something is broken and we can tell.
 *
 * <p>This class uses plain SQL instead of JPA. JPA keeps loaded rows in a cache, and an old balance from a
 * cache is exactly what a ledger must never use. docs/decisions/0002-changing-balances.md has the story.
 */
@Service
public class Ledger {

    private final JdbcClient jdbc;

    Ledger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Moves money from one account to another, or throws and changes nothing.
     *
     * @param referenceId the transfer, top-up or withdrawal this belongs to
     */
    // MANDATORY: the caller's own changes must succeed or fail together with the money movement.
    @Transactional(propagation = Propagation.MANDATORY)
    public void move(LedgerKind kind, UUID referenceId, UUID fromAccountId, UUID toAccountId, long amountPaise) {
        if (amountPaise <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        if (fromAccountId.equals(toAccountId)) {
            throw new IllegalArgumentException("Cannot move money within one account");
        }

        UUID transactionId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        jdbc.sql("insert into ledger_transactions (id, kind, reference_id, created_at) values (?, ?, ?, ?)")
                .params(transactionId, kind.name(), referenceId, now)
                .update();

        // Always change the account with the smaller id first. If A pays B while B pays A, both transactions
        // then start with the same account, so one waits for the other. In "from, to" order, each would hold
        // the row that the other needs, and both would wait forever: a deadlock.
        Long fromBalance;
        Long toBalance;
        if (fromAccountId.compareTo(toAccountId) < 0) {
            fromBalance = changeBalance(fromAccountId, -amountPaise);
            toBalance = changeBalance(toAccountId, amountPaise);
        } else {
            toBalance = changeBalance(toAccountId, amountPaise);
            fromBalance = changeBalance(fromAccountId, -amountPaise);
        }

        jdbc.sql("""
                insert into ledger_entries (transaction_id, account_id, amount_paise, balance_after_paise, created_at)
                values (?, ?, ?, ?, ?), (?, ?, ?, ?, ?)
                """)
                .params(transactionId, fromAccountId, -amountPaise, fromBalance, now,
                        transactionId, toAccountId, amountPaise, toBalance, now)
                .update();
    }

    /**
     * Adds the amount (or subtracts it when negative) and returns the new balance.
     *
     * <p>The check and the change are one SQL statement. PostgreSQL locks the row for it until the transaction
     * ends, so two transfers can never both see the same old balance and spend the same rupee.
     */
    private Long changeBalance(UUID accountId, long amountPaise) {
        // System accounts take part in almost every movement. If we kept a balance for them, every transfer
        // would queue for that one row. Their balance is the sum of their entries, computed when needed.
        if (Account.isSystem(accountId)) {
            return null;
        }
        return jdbc.sql("""
                update accounts set balance_paise = balance_paise + :amount
                where id = :id and balance_paise + :amount >= 0
                returning balance_paise
                """)
                .param("amount", amountPaise)
                .param("id", accountId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INSUFFICIENT_FUNDS",
                        "Not enough money in the wallet"));
    }

    public List<LedgerEntryView> findLatest(UUID accountId, int limit) {
        return jdbc.sql("""
                select e.id, t.kind, e.amount_paise, e.balance_after_paise, e.created_at
                from ledger_entries e join ledger_transactions t on t.id = e.transaction_id
                where e.account_id = ?
                order by e.id desc
                limit ?
                """)
                .params(accountId, limit)
                .query((row, n) -> new LedgerEntryView(row.getLong("id"), LedgerKind.valueOf(row.getString("kind")),
                        row.getLong("amount_paise"), row.getLong("balance_after_paise"),
                        row.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }
}
