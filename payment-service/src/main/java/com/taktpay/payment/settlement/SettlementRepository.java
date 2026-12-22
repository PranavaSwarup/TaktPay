package com.taktpay.payment.settlement;

import com.taktpay.payment.bank.SettlementBatch;
import com.taktpay.payment.settlement.Difference.Status;
import com.taktpay.payment.settlement.Difference.Type;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All the SQL of the bank reconciliation. {@link SettlementService} decides, this class only looks and saves. */
@Repository
class SettlementRepository {

    /** A line of the file next to our own record of it. {@code ourStatus} is null when we have no record. */
    record Pair(UUID reference, SettlementLine.Status bankStatus, long bankAmountPaise,
                String ourStatus, Long ourAmountPaise) {}

    private final JdbcClient jdbc;
    private final JdbcTemplate batchJdbc;

    SettlementRepository(JdbcClient jdbc, JdbcTemplate batchJdbc) {
        this.jdbc = jdbc;
        this.batchJdbc = batchJdbc;
    }

    // ---- the file ----

    boolean isDone(String batchId) {
        return jdbc.sql("select exists (select 1 from settlement_runs where batch_id = ?)")
                .param(batchId).query(Boolean.class).single();
    }

    void saveLines(String batchId, List<SettlementLine> lines) {
        batchJdbc.batchUpdate("""
                insert into settlement_lines (batch_id, reference, bank_tx_id, kind, amount_paise, status)
                values (?, ?, ?, ?, ?, ?)
                on conflict do nothing""",
                lines, 500, (row, line) -> {
                    row.setString(1, batchId);
                    row.setObject(2, line.reference());
                    row.setString(3, line.bankTxId());
                    row.setString(4, line.kind().name());
                    row.setLong(5, line.amountPaise());
                    row.setString(6, line.status().name());
                });
    }

    /** The lines that don't say exactly the same as our own records. In a good file there are none. */
    List<Pair> findLinesThatDisagree(String batchId) {
        return jdbc.sql("""
                select l.reference, l.status as bank_status, l.amount_paise as bank_amount,
                       p.status as our_status, p.amount_paise as our_amount
                from settlement_lines l
                left join bank_payments p on p.reference = l.reference and p.kind = l.kind
                where l.batch_id = ?
                  and not (l.status = 'SETTLED'
                           and coalesce(p.status = 'SUCCEEDED' and p.amount_paise = l.amount_paise, false))
                """)
                .param(batchId)
                .query((row, n) -> new Pair(row.getObject("reference", UUID.class),
                        SettlementLine.Status.valueOf(row.getString("bank_status")), row.getLong("bank_amount"),
                        row.getString("our_status"), row.getObject("our_amount", Long.class)))
                .list();
    }

    // ---- payments that no file mentions ----

    /** A payment missing from an earlier file already had its second chance, so now a person must look. */
    void escalateStillMissing(String batchId) {
        jdbc.sql("""
                update settlement_differences d
                set status = 'NEEDS_REVIEW', note = 'Also missing from file ' || :batch, updated_at = now()
                where status = 'WAITING_FOR_NEXT_FILE' and batch_id <> :batch
                  and not exists (select 1 from settlement_lines l where l.reference = d.reference)
                """)
                .param("batch", batchId).update();
    }

    /** Whether we were still waiting or already worried: the payment is in the bank's file after all. */
    void closeThoseThatArrived(String batchId) {
        jdbc.sql("""
                update settlement_differences d
                set status = 'FIXED_AUTOMATICALLY', note = 'Arrived in file ' || :batch, updated_at = now()
                where type = 'NOT_IN_FILE' and status in ('WAITING_FOR_NEXT_FILE', 'NEEDS_REVIEW')
                  and exists (select 1 from settlement_lines l where l.reference = d.reference and l.batch_id = :batch)
                """)
                .param("batch", batchId).update();
    }

    /** Everything we call successful, that finished before the bank's day ended, and that is in no file yet. */
    int recordMissingFromFile(SettlementBatch batch) {
        return jdbc.sql("""
                insert into settlement_differences
                    (id, batch_id, reference, type, status, our_amount_paise, created_at, updated_at)
                select gen_random_uuid(), :batch, p.reference, 'NOT_IN_FILE', 'WAITING_FOR_NEXT_FILE',
                       p.amount_paise, now(), now()
                from bank_payments p
                where p.status = 'SUCCEEDED' and p.updated_at < :closedAt
                  and not exists (select 1 from settlement_lines l where l.reference = p.reference)
                on conflict (reference, type) do nothing
                """)
                .param("batch", batch.id()).param("closedAt", utc(batch.closedAt())).update();
    }

    // ---- differences and runs ----

    /** Returns false when we already knew about this one. */
    boolean record(String batchId, Pair pair, Type type, Status status, String note) {
        return jdbc.sql("""
                insert into settlement_differences (id, batch_id, reference, type, status,
                    our_amount_paise, bank_amount_paise, note, created_at, updated_at)
                values (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, now(), now())
                on conflict (reference, type) do nothing
                """)
                .params(batchId, pair.reference(), type.name(), status.name(),
                        pair.ourAmountPaise(), pair.bankAmountPaise(), note)
                .update() == 1;
    }

    void saveRun(SettlementRun run) {
        jdbc.sql("""
                insert into settlement_runs (batch_id, closed_at, lines, differences, finished_at)
                values (?, ?, ?, ?, ?) on conflict do nothing""")
                .params(run.batchId(), utc(run.closedAt()), run.lines(), run.differences(), utc(run.finishedAt()))
                .update();
    }

    List<SettlementRun> findLatestRuns() {
        return jdbc.sql("select * from settlement_runs order by closed_at desc limit 10")
                .query((row, n) -> new SettlementRun(row.getString("batch_id"), instant(row, "closed_at"),
                        row.getInt("lines"), row.getInt("differences"), instant(row, "finished_at")))
                .list();
    }

    List<Difference> findOpen() {
        return jdbc.sql("""
                select * from settlement_differences
                where status in ('WAITING_FOR_NEXT_FILE', 'NEEDS_REVIEW') order by created_at limit 100""")
                .query((row, n) -> new Difference(row.getObject("id", UUID.class), row.getString("batch_id"),
                        row.getObject("reference", UUID.class), Type.valueOf(row.getString("type")),
                        Status.valueOf(row.getString("status")), row.getObject("our_amount_paise", Long.class),
                        row.getObject("bank_amount_paise", Long.class), row.getString("note"),
                        instant(row, "created_at")))
                .list();
    }

    long countNeedsReview() {
        return jdbc.sql("select count(*) from settlement_differences where status = 'NEEDS_REVIEW'")
                .query(Long.class).single();
    }

    boolean resolve(UUID id, String note) {
        return jdbc.sql("""
                update settlement_differences set status = 'RESOLVED_BY_HAND', note = ?, updated_at = now()
                where id = ? and status in ('WAITING_FOR_NEXT_FILE', 'NEEDS_REVIEW')""")
                .params(note, id).update() == 1;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
}
