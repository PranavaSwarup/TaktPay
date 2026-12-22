package com.taktpay.notification;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Event.TransferCompleted;
import com.taktpay.common.events.Event.UserRegistered;
import com.taktpay.common.events.Event.WithdrawalReleased;
import com.taktpay.common.events.EventCodec;
import com.taktpay.common.events.Topics;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@Import(Containers.class)
class NotificationTest {

    @Autowired MockMvc mvc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired EventCodec codec;

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @Test
    void tellsBothSidesOfATransferOnceEvenWhenTheEventArrivesTwice() throws Exception {
        String transfer = codec.write(UUID.randomUUID(), new TransferCompleted(UUID.randomUUID(),
                alice, "alice", bob, "bob", 1_23_456_78L, "rent", Instant.now()));
        kafka.send(Topics.WALLET_EVENTS, alice.toString(), transfer);
        kafka.send(Topics.WALLET_EVENTS, alice.toString(), transfer);
        // Sent last with the same key, so once it shows up, both copies above were handled.
        send(Topics.WALLET_EVENTS, new WithdrawalReleased(UUID.randomUUID(), alice, 500_00, "Bank refused"));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> notificationsOf(alice)
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].title").value("Withdrawal failed"))
                .andExpect(jsonPath("$[1].body").value("You sent ₹1,23,456.78 to @bob.")));
        notificationsOf(bob)
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].body").value("You received ₹1,23,456.78 from @alice."));
    }

    @Test
    void welcomesANewUser() {
        send(Topics.USER_EVENTS, new UserRegistered(alice, "alice", "Alice Rao"));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> notificationsOf(alice)
                .andExpect(jsonPath("$[0].title").value("Welcome to TaktPay")));
    }

    @Test
    void refusesRequestsWithoutAToken() throws Exception {
        mvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized());
    }

    private void send(String topic, Event event) {
        kafka.send(topic, alice.toString(), codec.write(UUID.randomUUID(), event));
    }

    private ResultActions notificationsOf(UUID user) throws Exception {
        return mvc.perform(get("/api/notifications").with(jwt().jwt(token -> token.subject(user.toString()))))
                .andExpect(status().isOk());
    }
}
