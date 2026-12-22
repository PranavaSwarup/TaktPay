package com.taktpay.wallet.ledger;

import com.taktpay.common.web.ApiException;
import com.taktpay.wallet.account.Account;
import com.taktpay.wallet.account.AccountRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The heart of TaktPay. Every rupee that moves, moves through {@link #move}.
 *
 * <p>Double-entry bookkeeping: money is never created or destroyed, it only goes from one account to
 * another. So each movement writes two entries, minus on one side and plus on the other, and the sum of
 * all entries in the whole system is always zero. If it isn't, something is broken and we can tell.
 */
@Service
public class Ledger {

    private final AccountRepository accounts;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final EntityManager entityManager;

    Ledger(AccountRepository accounts, LedgerTransactionRepository transactions, LedgerEntryRepository entries,
           EntityManager entityManager) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entries = entries;
        this.entityManager = entityManager;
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

        // Step 1: lock the user accounts, always in the same order.
        List<UUID> userAccountIds = Stream.of(fromAccountId, toAccountId).filter(id -> !isSystem(id)).toList();
        Map<UUID, Account> locked = accounts.lockAll(userAccountIds).stream()
                .collect(Collectors.toMap(Account::getId, Function.identity()));

        // Step 2: read the balances again, now that nobody else can change them. The caller may have loaded these
        // accounts before we got the lock, and Hibernate would keep serving that old copy from its cache.
        // Without this line, two parallel transfers start from the same old balance and money goes missing.
        locked.values().forEach(entityManager::refresh);

        // Step 3: write both halves.
        Instant now = Instant.now();
        UUID transactionId = transactions.save(new LedgerTransaction(kind, referenceId, now)).getId();
        writeEntry(transactionId, fromAccountId, -amountPaise, locked, now);
        writeEntry(transactionId, toAccountId, amountPaise, locked, now);
    }

    private void writeEntry(UUID transactionId, UUID accountId, long amountPaise,
                            Map<UUID, Account> locked, Instant now) {
        Long balanceAfter = null;
        // System accounts take part in almost every movement. If we kept a balance for them, every transfer
        // would queue for that one row. Their balance is the sum of their entries, computed when needed.
        if (!isSystem(accountId)) {
            Account account = locked.get(accountId);
            if (account == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found");
            }
            account.apply(amountPaise);
            balanceAfter = account.getBalancePaise();
        }
        entries.save(new LedgerEntry(transactionId, accountId, amountPaise, balanceAfter, now));
    }

    private static boolean isSystem(UUID accountId) {
        return accountId.equals(Account.BANK) || accountId.equals(Account.HOLDS);
    }
}
