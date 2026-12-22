package com.taktpay.payment.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

/** Real HTTP calls to a tiny bank that we can break and repair. No Spring needed. */
class BankCircuitBreakerTest {

    private final AtomicInteger callsReceived = new AtomicInteger();
    private volatile int bankAnswers = 200;
    private HttpServer server;
    private CircuitBreaker breaker;
    private BankClient bank;

    @BeforeEach
    void startBank() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            callsReceived.incrementAndGet();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            byte[] body = "{\"status\":\"PENDING\"}".getBytes();
            exchange.sendResponseHeaders(bankAnswers, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String url = "http://localhost:" + server.getAddress().getPort();
        breaker = CircuitBreaker.of("bank", CircuitBreakerConfiguration.config(Duration.ofMillis(300)));
        bank = new BankClient(RestClient.builder(), new BankProperties(url, "http://unused", "secret"), breaker);
    }

    @AfterEach
    void stopBank() {
        server.stop(0);
    }

    @Test
    void opensWhenTheBankFailsAndClosesWhenItIsBack() {
        bankAnswers = 500;
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(this::pay).isInstanceOf(HttpServerErrorException.class);
        }
        assertThat(breaker.getState()).isEqualTo(State.OPEN);

        assertThatThrownBy(this::pay).isInstanceOf(CallNotPermittedException.class);
        assertThat(callsReceived).as("the sixth call never left our service").hasValue(5);

        bankAnswers = 200;
        await().until(() -> breaker.getState() == State.HALF_OPEN);
        for (int i = 0; i < 3; i++) {
            pay();
        }
        assertThat(breaker.getState()).isEqualTo(State.CLOSED);
    }

    @Test
    void opensAgainWhenTheTestCallsFail() {
        bankAnswers = 500;
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(this::pay).isInstanceOf(HttpServerErrorException.class);
        }
        await().until(() -> breaker.getState() == State.HALF_OPEN);
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(this::pay).isInstanceOf(HttpServerErrorException.class);
        }
        assertThat(breaker.getState()).isEqualTo(State.OPEN);
    }

    @Test
    void notFoundIsAnAnswerAndNotAFailure() {
        bankAnswers = 404;
        for (int i = 0; i < 20; i++) {
            assertThat(bank.find(UUID.randomUUID())).isEmpty();
        }
        assertThat(breaker.getState()).isEqualTo(State.CLOSED);
    }

    private void pay() {
        bank.createPayout(UUID.randomUUID(), 10_000);
    }
}
