package com.taktpay.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.Topics;
import com.taktpay.wallet.account.Account;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class DeadLetterTest extends WalletTestBase {

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired MeterRegistry metrics;
    @Autowired MockMvc mvc;

    /** A top-up arrives for a wallet that doesn't exist. It is parked, we fix the cause, and replay it. */
    @Test
    void aParkedMessageIsHandledAfterReplay() throws Exception {
        UUID user = UUID.randomUUID();
        Event topUp = new Event.TopUpSucceeded(UUID.randomUUID(), user, 700);
        kafka.send(Topics.PAYMENT_EVENTS, user.toString(), messageOf(topUp));
        Awaitility.await().atMost(Duration.ofSeconds(60)).until(() ->
                metrics.counter("taktpay.dead.letters").count() == 1);

        accounts.save(Account.forUser(user, newHandle()));
        // The counter goes up a moment before the message reaches the topic, so ask until it is there.
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mvc.perform(post("/actuator/deadletters").contentType(MediaType.APPLICATION_JSON).content("{}"))
                        .andExpect(jsonPath("$.replayed").value(1)));

        Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(balanceOf(user)).isEqualTo(700));
    }
}
