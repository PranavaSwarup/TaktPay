package com.taktpay;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;

/** Uses a real Redis, and a tiny fake user-service that answers 200 to everything. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayTest {

    static HttpServer fakeUserService;

    @TestConfiguration
    static class Containers {

        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redis() {
            return new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
        }
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws Exception {
        fakeUserService = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        fakeUserService.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        fakeUserService.start();
        registry.add("USER_SERVICE_URL", () -> "http://localhost:" + fakeUserService.getAddress().getPort());
        registry.add("PAYMENT_SERVICE_URL", () -> "http://localhost:1"); // nothing listens here
        registry.add("RATE_LIMIT_PER_SECOND", () -> 1);
        registry.add("RATE_LIMIT_BURST", () -> 5);
    }

    @AfterAll
    static void stop() {
        fakeUserService.stop(0);
    }

    @LocalServerPort
    int port;
    WebTestClient client;

    @BeforeEach
    void createClient() {
        client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void theDashboardIsPublicButTheApiIsNot() {
        client.get().uri("/").exchange().expectStatus().isOk();
        client.get().uri("/api/wallet").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void tooManyRequestsAreRefused() throws Exception {
        // 15 at once from one IP address: about 5 fit in the bucket and the rest get 429.
        Map<Integer, Long> countByStatus = IntStream.range(0, 15).parallel()
                .mapToObj(i -> client.post().uri("/api/auth/login").exchange()
                        .returnResult(Void.class).getStatus().value())
                .collect(Collectors.groupingBy(s -> s, Collectors.counting()));

        assertThat(countByStatus.get(200)).isBetween(1L, 8L);
        assertThat(countByStatus.get(429)).isGreaterThan(5L);
        Thread.sleep(3000); // let the bucket refill, so the other tests aren't refused
    }

    @Test
    void aServiceThatIsDownGives503() {
        client.post().uri("/api/webhooks/bank").exchange().expectStatus().isEqualTo(503);
    }
}
