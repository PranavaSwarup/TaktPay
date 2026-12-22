package com.taktpay.payment.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taktpay.payment.PaymentTestContainers;
import com.taktpay.payment.bank.BankClient;
import com.taktpay.payment.bank.BankOperation;
import com.taktpay.payment.bank.SettlementBatch;
import com.taktpay.payment.settlement.Difference.Status;
import com.taktpay.payment.settlement.Difference.Type;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The real service and database. The test plays the bank and writes its files. */
@SpringBootTest(properties = "taktpay.recovery.check-every=1h") // only the settlement may repair things here
@Import(PaymentTestContainers.class)
class SettlementTest {

    private static final String HEADER = "bank_tx_id,reference,kind,amount_paise,status\n";

    @Autowired SettlementService settlement;
    @Autowired JdbcClient jdbc;
    @MockitoBean BankClient bank;

    private final List<SettlementBatch> batches = new ArrayList<>();

    @BeforeEach
    void startEmpty() {
        jdbc.sql("truncate topups, withdrawals, outbox, settlement_lines, settlement_runs, settlement_differences")
                .update();
        when(bank.settlementBatches()).thenReturn(batches);
    }

    @Test
    void aFileThatAgreesHasNoDifferences() {
        String file = "";
        for (int i = 0; i < 5; i++) {
            file += line(topUp("SUCCEEDED", 10_000), "CHARGE", 10_000, "SETTLED");
            file += line(withdrawal("COMPLETED", 20_000), "PAYOUT", 20_000, "SETTLED");
        }
        bankPublishes("day-1", file);

        SettlementRun run = settlement.compareNewFiles().getFirst();
        assertThat(run.lines()).isEqualTo(10);
        assertThat(run.differences()).isZero();
        assertThat(settlement.openDifferences()).isEmpty();
    }

    @Test
    void finishesPaymentsWhoseWebhookWasLost() {
        UUID topUp = topUp("PENDING", 50_000);
        UUID withdrawal = withdrawal("PAYOUT_PENDING", 60_000);
        bankConfirms(topUp, BankOperation.Kind.CHARGE);
        bankConfirms(withdrawal, BankOperation.Kind.PAYOUT);
        bankPublishes("day-1", line(topUp, "CHARGE", 50_000, "SETTLED") + line(withdrawal, "PAYOUT", 60_000, "SETTLED"));

        assertThat(settlement.compareNewFiles().getFirst().differences()).isEqualTo(2);

        assertThat(statusOf("topups", topUp)).isEqualTo("SUCCEEDED");
        assertThat(statusOf("withdrawals", withdrawal)).isEqualTo("CAPTURING");
        assertThat(difference(topUp, Type.MISSED_WEBHOOK)).isEqualTo(Status.FIXED_AUTOMATICALLY);
        assertThat(eventsAbout(topUp)).isEqualTo(1);
        assertThat(settlement.openDifferences()).isEmpty();
    }

    @Test
    void doesNotTrustTheFileWhenTheBankItselfDoesNotConfirm() {
        UUID topUp = topUp("PENDING", 50_000);
        when(bank.find(topUp)).thenReturn(Optional.empty());
        bankPublishes("day-1", line(topUp, "CHARGE", 50_000, "SETTLED"));

        settlement.compareNewFiles();

        assertThat(statusOf("topups", topUp)).isEqualTo("PENDING");
        assertThat(difference(topUp, Type.MISSED_WEBHOOK)).isEqualTo(Status.NEEDS_REVIEW);
    }

    @Test
    void neverTouchesMoneyWhenAPersonMustDecide() {
        UUID reversed = topUp("SUCCEEDED", 50_000);
        UUID wrongAmount = topUp("SUCCEEDED", 50_000);
        UUID waitingWithWrongAmount = topUp("PENDING", 50_000);
        UUID failedHere = withdrawal("FAILED", 70_000);
        UUID unknown = UUID.randomUUID();
        bankPublishes("day-1", line(reversed, "CHARGE", 50_000, "REVERSED")
                + line(wrongAmount, "CHARGE", 49_500, "SETTLED")
                + line(waitingWithWrongAmount, "CHARGE", 49_500, "SETTLED")
                + line(failedHere, "PAYOUT", 70_000, "SETTLED")
                + line(unknown, "CHARGE", 80_000, "SETTLED"));

        assertThat(settlement.compareNewFiles().getFirst().differences()).isEqualTo(5);

        assertThat(difference(reversed, Type.REVERSED_BY_BANK)).isEqualTo(Status.NEEDS_REVIEW);
        assertThat(difference(wrongAmount, Type.WRONG_AMOUNT)).isEqualTo(Status.NEEDS_REVIEW);
        assertThat(difference(waitingWithWrongAmount, Type.WRONG_AMOUNT)).isEqualTo(Status.NEEDS_REVIEW);
        assertThat(difference(failedHere, Type.NOT_IN_OUR_RECORDS)).isEqualTo(Status.NEEDS_REVIEW);
        assertThat(difference(unknown, Type.NOT_IN_OUR_RECORDS)).isEqualTo(Status.NEEDS_REVIEW);
        assertThat(statusOf("topups", reversed)).isEqualTo("SUCCEEDED");
        assertThat(statusOf("topups", waitingWithWrongAmount)).isEqualTo("PENDING");
        assertThat(jdbc.sql("select count(*) from outbox").query(Long.class).single()).isZero();
        verify(bank, never()).find(any());

        UUID id = settlement.openDifferences().getFirst().id();
        assertThat(settlement.resolve(id, "Called the bank, they sent the money again")).isTrue();
        assertThat(settlement.resolve(id, "again")).as("already closed").isFalse();
        assertThat(settlement.openDifferences()).hasSize(4);
    }

    @Test
    void aPaymentMissingFromOneFileMayComeInTheNext() {
        UUID late = topUp("SUCCEEDED", 10_000);
        UUID lost = topUp("SUCCEEDED", 20_000);
        bankPublishes("day-1", "");
        settlement.compareNewFiles();
        assertThat(difference(late, Type.NOT_IN_FILE)).isEqualTo(Status.WAITING_FOR_NEXT_FILE);
        assertThat(difference(lost, Type.NOT_IN_FILE)).isEqualTo(Status.WAITING_FOR_NEXT_FILE);

        bankPublishes("day-2", line(late, "CHARGE", 10_000, "SETTLED"));
        settlement.compareNewFiles();
        assertThat(difference(late, Type.NOT_IN_FILE)).isEqualTo(Status.FIXED_AUTOMATICALLY);
        assertThat(difference(lost, Type.NOT_IN_FILE)).isEqualTo(Status.NEEDS_REVIEW);
    }

    @Test
    void comparingTheSameFileAgainChangesNothing() {
        UUID missed = topUp("PENDING", 50_000);
        bankConfirms(missed, BankOperation.Kind.CHARGE);
        bankPublishes("day-1", line(missed, "CHARGE", 50_000, "SETTLED")
                + line(UUID.randomUUID(), "CHARGE", 80_000, "SETTLED"));
        settlement.compareNewFiles();
        assertThat(settlement.compareNewFiles()).as("the file is done").isEmpty();

        jdbc.sql("delete from settlement_runs").update(); // as if we had crashed just before the last step
        assertThat(settlement.compareNewFiles().getFirst().differences()).isZero();
        assertThat(eventsAbout(missed)).isEqualTo(1);
        assertThat(settlement.openDifferences()).hasSize(1);
    }

    @Test
    void refusesAFileThatLooksDifferent() {
        assertThatThrownBy(() -> SettlementLine.parseFile("reference,amount\n"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SettlementLine.parseFile(HEADER + "a,b,c\n"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- helpers ----

    private UUID topUp(String status, long amountPaise) {
        return insert("topups", status, amountPaise);
    }

    private UUID withdrawal(String status, long amountPaise) {
        return insert("withdrawals", status, amountPaise);
    }

    private UUID insert(String table, String status, long amountPaise) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into " + table + " (id, user_id, idempotency_key, amount_paise, status, created_at, updated_at)"
                        + " values (?, ?, 'key', ?, ?, now() - interval '1 hour', now() - interval '1 hour')")
                .params(id, UUID.randomUUID(), amountPaise, status).update();
        return id;
    }

    private static String line(UUID reference, String kind, long amountPaise, String status) {
        return String.join(",", "bank-" + reference, reference.toString(), kind, Long.toString(amountPaise), status) + "\n";
    }

    private void bankPublishes(String batchId, String lines) {
        batches.add(new SettlementBatch(batchId, Instant.now()));
        when(bank.settlementFile(batchId)).thenReturn(HEADER + lines);
    }

    private void bankConfirms(UUID reference, BankOperation.Kind kind) {
        when(bank.find(reference)).thenReturn(Optional.of(
                new BankOperation("bank-1", reference, kind, BankOperation.Status.SUCCEEDED, null)));
    }

    private String statusOf(String table, UUID id) {
        return jdbc.sql("select status from " + table + " where id = ?").param(id).query(String.class).single();
    }

    private Status difference(UUID reference, Type type) {
        return Status.valueOf(jdbc.sql("select status from settlement_differences where reference = ? and type = ?")
                .params(reference, type.name()).query(String.class).single());
    }

    private long eventsAbout(UUID id) {
        return jdbc.sql("select count(*) from outbox where message_key = ?").param(id.toString())
                .query(Long.class).single();
    }
}
