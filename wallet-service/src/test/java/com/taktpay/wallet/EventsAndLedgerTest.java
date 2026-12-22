package com.taktpay.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Topics;
import java.time.Duration;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

class EventsAndLedgerTest extends WalletTestBase {

    @Autowired KafkaTemplate<String, String> kafka;

    private void deliver(String topic, UUID key, String message) {
        kafka.send(topic, key.toString(), message);
    }

    private void waitForBalance(UUID userId, long expected) {
        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(accounts.findByUserId(userId)).hasValueSatisfying(
                        account -> assertThat(account.getBalancePaise()).isEqualTo(expected)));
    }

    @Test
    void registrationOpensAWalletAndADuplicateTopUpEventCreditsOnce() {
        UUID user = UUID.randomUUID();
        deliver(Topics.USER_EVENTS, user, messageOf(new Event.UserRegistered(user, newHandle(), "Asha")));
        waitForBalance(user, 0);

        UUID topUp = UUID.randomUUID();
        String message = messageOf(new Event.TopUpSucceeded(topUp, user, 5_000));
        deliver(Topics.PAYMENT_EVENTS, topUp, message);
        deliver(Topics.PAYMENT_EVENTS, topUp, message);
        // A later event with the same key proves that both copies were handled.
        deliver(Topics.PAYMENT_EVENTS, topUp, messageOf(new Event.TopUpSucceeded(UUID.randomUUID(), user, 1)));

        waitForBalance(user, 5_001);
        assertThat(reconciliation.run().ok()).isTrue();
    }

    @Test
    void failedPayoutGivesTheMoneyBack() {
        UUID user = newUser(newHandle(), 5_000);
        UUID withdrawal = UUID.randomUUID();

        deliver(Topics.PAYMENT_EVENTS, withdrawal, messageOf(new Event.WithdrawalRequested(withdrawal, user, 3_000)));
        waitForBalance(user, 2_000);
        assertThat(eventCount("WithdrawalHeld", withdrawal)).isEqualTo(1);

        deliver(Topics.PAYMENT_EVENTS, withdrawal,
                messageOf(new Event.WithdrawalPayoutFailed(withdrawal, "bank said no")));
        waitForBalance(user, 5_000);
        assertThat(reconciliation.run().ok()).isTrue();
    }

    @Test
    void withdrawalWithoutEnoughMoneyIsRefused() {
        UUID user = newUser(newHandle(), 100);
        UUID withdrawal = UUID.randomUUID();

        deliver(Topics.PAYMENT_EVENTS, withdrawal, messageOf(new Event.WithdrawalRequested(withdrawal, user, 3_000)));

        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(eventCount("WithdrawalHoldRejected", withdrawal)).isEqualTo(1));
        assertThat(balanceOf(user)).isEqualTo(100);
    }

    @Test
    void databaseRefusesALopsidedOrEditedLedger() {
        UUID user = newUser(newHandle(), 100);
        UUID account = accounts.findByUserId(user).orElseThrow().getId();

        assertThatThrownBy(() -> transaction.executeWithoutResult(tx -> {
            UUID id = UUID.randomUUID();
            jdbc.sql("insert into ledger_transactions values (?, 'TOP_UP', ?, now())").params(id, id).update();
            jdbc.sql("""
                    insert into ledger_entries (transaction_id, account_id, amount_paise, created_at)
                    values (?, ?, 500, now())""").params(id, account).update();
        })).hasStackTraceContaining("does not add up to zero");

        assertThatThrownBy(() -> jdbc.sql("update ledger_entries set amount_paise = 1 where account_id = ?")
                .param(account).update()).hasStackTraceContaining("append-only");
    }
}
