package com.taktpay.assistant;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Event.TopUpCredited;
import com.taktpay.common.events.Event.TransferCompleted;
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
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The whole path without a Gemini key: Kafka event, read model, rules engine, HTTP answer. */
@SpringBootTest(properties = "taktpay.gemini.api-key=")
@AutoConfigureMockMvc
@Import(Containers.class)
class AssistantTest {

    @Autowired MockMvc mvc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired EventCodec codec;

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @Test
    void answersFromEventsAndKeepsUsersApart() throws Exception {
        send(new TopUpCredited(UUID.randomUUID(), alice, 5_000_00));
        send(transferToBob(250_00));
        send(transferToBob(100_00));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                ask(alice, "How much did I spend this week?")
                        .andExpect(jsonPath("$.engine").value("rules"))
                        .andExpect(jsonPath("$.answer").value("In the last 7 days you sent ₹350.00 in "
                                + "2 payments and received ₹0.00. You sent the most to @bob (₹350.00).")));
        ask(bob, "Show my transactions with @alice")
                .andExpect(jsonPath("$.answer", containsString("₹250.00 received from @alice")));
        ask(UUID.randomUUID(), "Show my latest transactions")
                .andExpect(jsonPath("$.answer").value("I found no matching transactions in the last 30 days."));
    }

    @Test
    void rejectsAnEmptyQuestion() throws Exception {
        mvc.perform(post("/api/assistant/chat").with(jwt().jwt(token -> token.subject(alice.toString())))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"message\": \" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    private TransferCompleted transferToBob(long amountPaise) {
        return new TransferCompleted(UUID.randomUUID(), alice, "alice", bob, "bob", amountPaise, "lunch",
                Instant.now());
    }

    private void send(Event event) {
        kafka.send(Topics.WALLET_EVENTS, alice.toString(), codec.write(UUID.randomUUID(), event));
    }

    private ResultActions ask(UUID user, String question) throws Exception {
        return mvc.perform(post("/api/assistant/chat").with(jwt().jwt(token -> token.subject(user.toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\": \"" + question + "\"}"))
                .andExpect(status().isOk());
    }
}
