package com.taktpay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs the real service against a real PostgreSQL and Kafka, started in Docker for the test. */
@SpringBootTest
@AutoConfigureMockMvc
class AuthFlowTest {

    /** As beans, the containers stop after the service does. @ServiceConnection fills in their addresses. */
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

    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper json;
    @Autowired
    JdbcClient jdbc;

    @Test
    void registeringLogsYouInAndPublishesAnEvent() throws Exception {
        JsonNode session = register("asha");

        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + session.get("accessToken").asString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handle").value("asha"));
        assertThat(jdbc.sql("select count(*) from outbox where body like '%UserRegistered%asha%'")
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void aHandleCanOnlyBeTakenOnce() throws Exception {
        register("bala");

        send("register", Map.of("handle", "bala", "fullName", "Other Bala", "password", "password123"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("HANDLE_TAKEN"));
    }

    @Test
    void wrongPasswordIsRefused() throws Exception {
        register("chitra");

        send("login", Map.of("handle", "chitra", "password", "not-the-password"))
                .andExpect(status().isUnauthorized());
        send("login", Map.of("handle", "chitra", "password", "password123"))
                .andExpect(status().isOk());
    }

    @Test
    void usingARefreshTokenTwiceEndsEverySession() throws Exception {
        String first = register("dev").get("refreshToken").asString();
        String second = read(refresh(first).andExpect(status().isOk())).get("refreshToken").asString();

        refresh(first).andExpect(status().isUnauthorized());  // the stolen copy
        refresh(second).andExpect(status().isUnauthorized()); // so the newer token stops working too
    }

    @Test
    void profilesNeedALogin() throws Exception {
        mvc.perform(get("/api/users/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void thePublishedKeyHasNoPrivateParts() throws Exception {
        mvc.perform(get("/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].n").exists())
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
    }

    private JsonNode register(String handle) throws Exception {
        return read(send("register", Map.of("handle", handle, "fullName", "Test User", "password", "password123"))
                .andExpect(status().isCreated()));
    }

    private ResultActions refresh(String token) throws Exception {
        return send("refresh", Map.of("refreshToken", token));
    }

    private ResultActions send(String action, Map<String, String> body) throws Exception {
        return mvc.perform(post("/api/auth/" + action)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
