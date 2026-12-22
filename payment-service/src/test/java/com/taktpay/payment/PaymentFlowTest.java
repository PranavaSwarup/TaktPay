package com.taktpay.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Event.WithdrawalCaptured;
import com.taktpay.common.events.Event.WithdrawalHeld;
import com.taktpay.common.events.Event.WithdrawalHoldRejected;
import com.taktpay.common.events.Event.WithdrawalReleased;
import com.taktpay.common.events.EventCodec;
import com.taktpay.common.events.Topics;
import com.taktpay.payment.bank.BankClient;
import com.taktpay.payment.bank.BankOperation;
import com.taktpay.payment.bank.BankOperation.Kind;
import com.taktpay.payment.bank.BankOperation.Status;
import com.taktpay.payment.bank.RecoveryJob;
import com.taktpay.payment.bank.WebhookSignature;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.client.ResourceAccessException;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** Runs the real service with a real database and Kafka. Only the bank and the wallet are played by the test. */
@SpringBootTest(properties = {
    "taktpay.recovery.stuck-after=0s", // everything waiting counts as stuck...
    "taktpay.recovery.check-every=1h"  // ...but the tests decide when the job runs
})
@AutoConfigureMockMvc
class PaymentFlowTest {

    /** As beans, the containers stop only after the service has shut down cleanly. */
    @TestConfiguration
    static class Containers {

        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:17-alpine");
        }

        @Bean
        @ServiceConnection
        KafkaContainer kafka() {
            return new KafkaContainer("apache/kafka:3.9.1");
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired EventCodec codec;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired WebhookSignature signature;
    @Autowired RecoveryJob recoveryJob;
    @MockitoBean BankClient bank;

    private final UUID user = UUID.randomUUID();

    @Test
    void topUpSucceedsOnceEvenWhenTheWebhookComesTwice() throws Exception {
        UUID id = start("/api/topups", "key", 50_000);
        verify(bank, timeout(5000)).createCharge(id, 50_000);

        webhook(id, Kind.CHARGE, Status.SUCCEEDED).andExpect(status().isNoContent());
        webhook(id, Kind.CHARGE, Status.SUCCEEDED).andExpect(status().isNoContent());

        assertThat(statusOf("/api/topups", id)).isEqualTo("SUCCEEDED");
        assertThat(eventsAbout(id)).containsExactly("TopUpSucceeded");
    }

    @Test
    void twoWebhooksAtTheSameMomentCreditOnce() throws Exception {
        UUID id = start("/api/topups", "key", 50_000);
        Callable<Integer> send = () ->
                webhook(id, Kind.CHARGE, Status.SUCCEEDED).andReturn().getResponse().getStatus();
        try (var pool = Executors.newFixedThreadPool(8)) {
            for (var result : pool.invokeAll(List.of(send, send, send, send, send, send, send, send))) {
                assertThat(result.get()).isEqualTo(204);
            }
        }
        assertThat(eventsAbout(id)).containsExactly("TopUpSucceeded");
    }

    @Test
    void failedTopUpCreditsNothing() throws Exception {
        UUID id = start("/api/topups", "key", 50_099);
        webhook(id, Kind.CHARGE, Status.FAILED).andExpect(status().isNoContent());
        assertThat(statusOf("/api/topups", id)).isEqualTo("FAILED");
        assertThat(eventsAbout(id)).isEmpty();
    }

    @Test
    void refusesWebhooksWithAWrongSignature() throws Exception {
        UUID id = start("/api/topups", "key", 50_000);
        byte[] body = webhookBody(id, Kind.CHARGE, Status.SUCCEEDED);
        String signatureOfOtherBody = signature.sign("{}".getBytes());

        mvc.perform(post("/api/webhooks/bank").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Bank-Signature", signatureOfOtherBody)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/webhooks/bank").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());

        assertThat(statusOf("/api/topups", id)).isEqualTo("PENDING");
    }

    @Test
    void sameKeyReturnsTheSamePaymentAndADifferentAmountIsRefused() throws Exception {
        UUID first = start("/api/withdrawals", "key", 10_000);
        UUID second = start("/api/withdrawals", "key", 10_000);
        assertThat(second).isEqualTo(first);
        assertThat(eventsAbout(first)).containsExactly("WithdrawalRequested");

        send("/api/withdrawals", "key", 20_000)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void identicalRequestsAtTheSameMomentCreateOnePayment() throws Exception {
        Callable<UUID> request = () -> start("/api/withdrawals", "key", 10_000);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var ids = pool.invokeAll(List.of(request, request, request, request, request, request, request, request))
                    .stream().map(future -> future.resultNow()).distinct().toList();
            assertThat(ids).hasSize(1);
            assertThat(eventsAbout(ids.getFirst())).containsExactly("WithdrawalRequested");
        }
    }

    @Test
    void withdrawalHappyPath() throws Exception {
        UUID id = heldWithdrawal(10_000);
        verify(bank, timeout(5000)).createPayout(id, 10_000);

        webhook(id, Kind.PAYOUT, Status.SUCCEEDED);
        webhook(id, Kind.PAYOUT, Status.SUCCEEDED);
        assertThat(statusOf("/api/withdrawals", id)).isEqualTo("CAPTURING");

        walletSays(id, new WithdrawalCaptured(id, user, 10_000));
        awaitStatus(id, "COMPLETED");
        assertThat(eventsAbout(id)).containsExactly("WithdrawalRequested", "WithdrawalPayoutSucceeded");
    }

    @Test
    void failedPayoutGivesTheMoneyBack() throws Exception {
        UUID id = heldWithdrawal(10_099);
        webhook(id, Kind.PAYOUT, Status.FAILED);
        assertThat(statusOf("/api/withdrawals", id)).isEqualTo("RELEASING");

        walletSays(id, new WithdrawalReleased(id, user, 10_099, "Declined"));
        awaitStatus(id, "FAILED");
        assertThat(eventsAbout(id)).containsExactly("WithdrawalRequested", "WithdrawalPayoutFailed");
    }

    @Test
    void refusedHoldEndsTheWithdrawalWithoutCallingTheBank() throws Exception {
        UUID id = start("/api/withdrawals", "key", 10_000);
        walletSays(id, new WithdrawalHoldRejected(id, user, 10_000, "Not enough balance"));
        awaitStatus(id, "FAILED");
        verify(bank, never()).createPayout(eq(id), anyLong());
    }

    @Test
    void recoveryAsksTheBankWhenTheWebhookWasLost() throws Exception {
        UUID id = heldWithdrawal(10_000);
        when(bank.find(id)).thenReturn(Optional.of(operation(id, Kind.PAYOUT, Status.SUCCEEDED)));
        recoveryJob.recoverStuckPayments();
        assertThat(statusOf("/api/withdrawals", id)).isEqualTo("CAPTURING");
    }

    @Test
    void recoveryRepeatsACallThatNeverReachedTheBank() throws Exception {
        when(bank.createPayout(any(), eq(12_300L)))
                .thenThrow(new ResourceAccessException("bank is down"))
                .thenAnswer(call -> operation(call.getArgument(0), Kind.PAYOUT, Status.PENDING));
        UUID id = heldWithdrawal(12_300);
        verify(bank, timeout(5000)).createPayout(id, 12_300);
        when(bank.find(id)).thenReturn(Optional.empty());

        recoveryJob.recoverStuckPayments();

        verify(bank, timeout(1000).times(2)).createPayout(id, 12_300);
        assertThat(statusOf("/api/withdrawals", id)).isEqualTo("PAYOUT_PENDING");
    }

    @Test
    void nobodyCanSeeAnotherUsersPayment() throws Exception {
        UUID id = start("/api/topups", "key", 50_000);
        mvc.perform(get("/api/topups/" + id).with(tokenOf(UUID.randomUUID()))).andExpect(status().isNotFound());
        mvc.perform(get("/api/topups/" + id)).andExpect(status().isUnauthorized());
    }

    @Test
    void refusesBadAmounts() throws Exception {
        send("/api/topups", "key", -5).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    // ---- helpers ----

    private UUID heldWithdrawal(long amountPaise) throws Exception {
        UUID id = start("/api/withdrawals", "key", amountPaise);
        walletSays(id, new WithdrawalHeld(id, user, amountPaise));
        awaitStatus(id, "PAYOUT_PENDING");
        return id;
    }

    private ResultActions send(String path, String key, long amountPaise) throws Exception {
        return mvc.perform(post(path).with(tokenOf(user)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"amountPaise\":" + amountPaise + "}"));
    }

    private UUID start(String path, String key, long amountPaise) throws Exception {
        String body = send(path, key, amountPaise).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("id").asString());
    }

    private String statusOf(String path, UUID id) throws Exception {
        String body = mvc.perform(get(path + "/" + id).with(tokenOf(user))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("status").asString();
    }

    private void awaitStatus(UUID id, String expected) {
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(statusOf("/api/withdrawals", id)).isEqualTo(expected));
    }

    private ResultActions webhook(UUID id, Kind kind, Status status) throws Exception {
        byte[] body = webhookBody(id, kind, status);
        return mvc.perform(post("/api/webhooks/bank").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Bank-Signature", signature.sign(body)));
    }

    private byte[] webhookBody(UUID id, Kind kind, Status status) {
        return json.writeValueAsBytes(operation(id, kind, status));
    }

    private static BankOperation operation(UUID id, Kind kind, Status status) {
        return new BankOperation("bank-1", id, kind, status, status == Status.FAILED ? "Declined" : null);
    }

    private void walletSays(UUID key, Event event) throws Exception {
        kafka.send(Topics.WALLET_EVENTS, key.toString(), codec.write(UUID.randomUUID(), event)).get();
    }

    private List<String> eventsAbout(UUID id) {
        return jdbc.sql("select body from outbox where message_key = ? order by id").param(id.toString())
                .query(String.class).list().stream().map(body -> codec.readEnvelope(body).type()).toList();
    }

    private static RequestPostProcessor tokenOf(UUID userId) {
        return jwt().jwt(token -> token.subject(userId.toString()).claim("handle", "asha"));
    }
}
