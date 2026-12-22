package com.taktpay.wallet.shard;

import com.taktpay.common.web.ApiException;
import com.taktpay.wallet.account.Account;
import com.taktpay.wallet.ledger.Ledger;
import com.taktpay.wallet.ledger.LedgerEntryView;
import com.taktpay.wallet.ledger.LedgerKind;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Lets many people pay the same wallet at the same moment.
 *
 * <p>The problem: every payment locks the receiver's balance until it commits. When 500 people pay one shop,
 * they queue for that single row, and it doesn't matter how many servers or connections we have.
 *
 * <p>The solution: split the shop's wallet into, say, 16 accounts. Each payment goes to one of them, so 16
 * payments can commit at the same time. A job moves the money into the main wallet every few seconds.
 *
 * <pre>
 * 500 payers ---> shard 0 .. shard 15 ---(sweep)---> main wallet ---> the shop spends or withdraws
 * </pre>
 *
 * <p>The price: a balance is now a sum over 17 rows, and spending may have to sweep first. That is why only
 * wallets that need it are split.
 */
@Service
public class WalletShards {

    private record ShardBalance(UUID id, UUID parentId, long balancePaise) {}

    record Shard(int index, long balancePaise) {}

    private final JdbcClient jdbc;
    private final Ledger ledger;
    private final TransactionTemplate newTransaction;
    private final Counter sweeps;

    WalletShards(JdbcClient jdbc, Ledger ledger, PlatformTransactionManager transactions, MeterRegistry metrics) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.newTransaction = new TransactionTemplate(transactions);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.sweeps = metrics.counter("taktpay.shard.sweeps");
    }

    /** Splits a wallet. Asking for the same split again does nothing, and the number can't be changed later. */
    @Transactional
    public void split(String handle, int count) {
        if (count < 2 || count > 32) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "BAD_SHARD_COUNT", "Choose between 2 and 32 shards");
        }
        int updated = jdbc.sql("update accounts set shard_count = ? where handle = ? and shard_count in (0, ?)")
                .params(count, handle, count).update();
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "CANNOT_SPLIT",
                    "No such wallet, or it already has a different number of shards");
        }
        jdbc.sql("""
                insert into accounts (id, type, parent_id, shard_index)
                select gen_random_uuid(), 'SHARD', a.id, i
                from accounts a, generate_series(0, a.shard_count - 1) i
                where a.handle = ?
                on conflict do nothing
                """)
                .param(handle).update();
    }

    /**
     * The account that should receive this payment: the wallet itself, or one of its shards. The payment's own
     * random id picks the shard, which spreads payments evenly without any counter that would need a lock.
     */
    public UUID accountToCredit(Account receiver, UUID paymentId) {
        if (receiver.getShardCount() == 0) {
            return receiver.getId();
        }
        int index = Math.floorMod(paymentId.hashCode(), receiver.getShardCount()); // % could be negative
        return jdbc.sql("select id from accounts where parent_id = ? and shard_index = ?")
                .params(receiver.getId(), index).query(UUID.class).single();
    }

    /** One statement, so a sweep that is running can't make money appear twice or not at all. */
    public long totalBalance(Account wallet) {
        if (wallet.getShardCount() == 0) {
            return wallet.getBalancePaise();
        }
        return jdbc.sql("select sum(balance_paise) from accounts where id = :id or parent_id = :id")
                .param("id", wallet.getId()).query(Long.class).single();
    }

    /**
     * Money is only spent from the main wallet, so bring everything there first. Returns false for a wallet
     * that isn't split.
     *
     * <p>Call this before locking any balance. Each sweep commits separately, and couldn't get a row that its
     * own caller has locked.
     */
    public boolean sweepWalletOf(UUID userId) {
        List<ShardBalance> shards = jdbc.sql("""
                select s.id, s.parent_id, s.balance_paise
                from accounts s join accounts wallet on wallet.id = s.parent_id
                where wallet.user_id = ?
                """)
                .param(userId).query(ShardBalance.class).list();
        shards.stream().filter(shard -> shard.balancePaise() > 0).forEach(this::sweep);
        return !shards.isEmpty();
    }

    void sweepAll() {
        jdbc.sql("""
                select id, parent_id, balance_paise from accounts
                where parent_id is not null and balance_paise > 0
                """)
                .query(ShardBalance.class).list().forEach(this::sweep);
    }

    /**
     * Moves what is in one shard to the main wallet, in a transaction of its own, so that locks are held only
     * briefly. {@link Ledger#move} locks the two accounts in the same order as every payment does. That is why a
     * sweep and a payment can never deadlock.
     *
     * <p>The balance was read without a lock, but only another sweep can lower it. If one was faster, the ledger
     * refuses to take the shard below zero, and there is nothing left to do.
     */
    private void sweep(ShardBalance shard) {
        try {
            newTransaction.executeWithoutResult(tx -> ledger.move(LedgerKind.SHARD_SWEEP, UUID.randomUUID(),
                    shard.id(), shard.parentId(), shard.balancePaise()));
            sweeps.increment();
        } catch (ApiException e) {
            if (!e.getCode().equals("INSUFFICIENT_FUNDS")) {
                throw e;
            }
        }
    }

    /**
     * The statement of a split wallet: payments into any shard, without our internal sweeps. There is no "balance
     * after", because each entry only knows the balance of its own shard.
     *
     * <p>"Lateral" runs the inner query once per account. So we read the latest few of each, not all of them.
     */
    public List<LedgerEntryView> findLatestEntries(Account wallet, int limit) {
        if (wallet.getShardCount() == 0) {
            return ledger.findLatest(wallet.getId(), limit);
        }
        return jdbc.sql("""
                select e.*
                from accounts a cross join lateral (
                    select e.id, t.kind, e.amount_paise, e.created_at
                    from ledger_entries e join ledger_transactions t on t.id = e.transaction_id
                    where e.account_id = a.id and t.kind <> 'SHARD_SWEEP'
                    order by e.id desc
                    limit :limit
                ) e
                where a.id = :id or a.parent_id = :id
                order by e.id desc
                limit :limit
                """)
                .param("id", wallet.getId()).param("limit", limit)
                .query((row, n) -> new LedgerEntryView(row.getLong("id"), LedgerKind.valueOf(row.getString("kind")),
                        row.getLong("amount_paise"), null, row.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    List<Shard> list(String handle) {
        return jdbc.sql("""
                select s.shard_index as index, s.balance_paise
                from accounts s join accounts wallet on wallet.id = s.parent_id
                where wallet.handle = ? order by s.shard_index
                """)
                .param(handle).query(Shard.class).list();
    }
}
