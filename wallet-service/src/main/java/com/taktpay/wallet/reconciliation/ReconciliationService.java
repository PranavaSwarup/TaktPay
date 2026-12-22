package com.taktpay.wallet.reconciliation;

import com.taktpay.wallet.account.Account;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Audits the books. It doesn't trust the rest of the code: it recomputes everything from the raw entries
 * and compares. Prometheus watches the result and raises an alert if a single paisa is missing.
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final JdbcClient jdbc;
    private volatile ReconciliationReport latest;

    ReconciliationService(JdbcClient jdbc, MeterRegistry metrics) {
        this.jdbc = jdbc;
        Gauge.builder("taktpay.ledger.drift.paise", () -> latest == null ? 0 : latest.ledgerSumPaise())
                .register(metrics);
        Gauge.builder("taktpay.reconciliation.ok", () -> latest == null || latest.ok() ? 1 : 0)
                .register(metrics);
    }

    // REPEATABLE_READ gives all three queries the same snapshot. Otherwise a transfer that commits between
    // two of them would look like missing money.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReconciliationReport run() {
        long ledgerSum = number("select coalesce(sum(amount_paise), 0) from ledger_entries");

        long mismatched = number("""
                select count(*)
                from accounts a
                left join (select account_id, sum(amount_paise) as total from ledger_entries group by account_id) e
                       on e.account_id = a.id
                where a.type in ('USER', 'SHARD') and a.balance_paise <> coalesce(e.total, 0)
                """);

        long held = jdbc.sql("select coalesce(sum(amount_paise), 0) from ledger_entries where account_id = ?")
                .param(Account.HOLDS).query(Long.class).single();
        long expectedHeld = number("""
                select (select coalesce(sum(amount_paise), 0) from transfers where status = 'PENDING_REVIEW')
                     + (select coalesce(sum(amount_paise), 0) from withdrawal_holds where status = 'HELD')
                """);
        long holdsDrift = held - expectedHeld;

        boolean ok = ledgerSum == 0 && mismatched == 0 && holdsDrift == 0;
        latest = new ReconciliationReport(ok, ledgerSum, mismatched, holdsDrift, Instant.now());
        if (!ok) {
            log.error("Reconciliation failed: {}", latest);
        }
        return latest;
    }

    private long number(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }
}
