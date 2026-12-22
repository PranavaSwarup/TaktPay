package com.taktpay.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import com.taktpay.bank.OperationController.CreateRequest;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"bank.processing-time=50ms", "bank.duplicate-percent=0"})
class MockBankTest {

    @Autowired OperationService service;
    @Autowired SettlementService settlements;
    @Autowired JsonMapper json;

    private final BlockingQueue<JsonNode> received = new LinkedBlockingQueue<>();
    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer shop;
    private String webhookUrl;

    /** A tiny server that plays the customer. It refuses the first webhook, to force a retry. */
    @BeforeEach
    void startShop() throws Exception {
        shop = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        shop.createContext("/", exchange -> {
            JsonNode body = json.readTree(exchange.getRequestBody().readAllBytes());
            boolean firstCall = calls.incrementAndGet() == 1;
            if (!firstCall && exchange.getRequestHeaders().containsKey("X-Bank-Signature")) {
                received.add(body);
            }
            exchange.sendResponseHeaders(firstCall ? 500 : 204, -1);
            exchange.close();
        });
        shop.start();
        webhookUrl = "http://localhost:" + shop.getAddress().getPort() + "/";
    }

    @AfterEach
    void stopShop() {
        shop.stop(0);
    }

    @Test
    void retriesTheWebhookUntilItIsAccepted() throws Exception {
        service.create(Operation.Kind.CHARGE, new CreateRequest("a", 5_000, webhookUrl));
        JsonNode webhook = received.poll(10, TimeUnit.SECONDS);
        assertThat(webhook).isNotNull();
        assertThat(webhook.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(webhook.get("reference").asString()).isEqualTo("a");
    }

    @Test
    void amountsEndingIn99FailAndRepeatedReferencesAreOneOperation() throws Exception {
        CreateRequest request = new CreateRequest("b", 5_099, webhookUrl);
        Operation first = service.create(Operation.Kind.PAYOUT, request);
        Operation again = service.create(Operation.Kind.PAYOUT, request);
        assertThat(again.id()).isEqualTo(first.id());

        assertThat(received.poll(10, TimeUnit.SECONDS).get("status").asString()).isEqualTo("FAILED");
        assertThat(received.poll(500, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void remembersEverythingAfterARestart(@TempDir Path folder) throws Exception {
        Operation open = new Operation(UUID.randomUUID(), "open", Operation.Kind.CHARGE, 5_000,
                Operation.Status.SUCCEEDED, null);
        service.restore(List.of(open));
        settlements.closeDay();
        settlements.add(open);
        Path file = folder.resolve("bank.json");
        new StateFile(file, json, service, settlements).save();

        SettlementService newSettlements = new SettlementService();
        OperationService newService = new OperationService(null, null, newSettlements, Duration.ZERO);
        new StateFile(file, json, newService, newSettlements).load();

        assertThat(newService.find("open")).contains(open);
        assertThat(newSettlements.state()).isEqualTo(settlements.state());
    }

    @Test
    void theFileListsTheMoneyThatMovedAndLateOperationsComeInTheNextOne() {
        String url = "http://localhost:1/nobody-listens";
        Operation normal = service.create(Operation.Kind.CHARGE, new CreateRequest("n", 5_000, url));
        Operation declined = service.create(Operation.Kind.CHARGE, new CreateRequest("d", 5_099, url));
        Operation reversed = service.create(Operation.Kind.PAYOUT, new CreateRequest("r", 5_097, url));
        Operation wrong = service.create(Operation.Kind.CHARGE, new CreateRequest("w", 5_096, url));
        Operation late = service.create(Operation.Kind.CHARGE, new CreateRequest("l", 5_095, url));
        await().until(() -> List.of("n", "d", "r", "w", "l").stream()
                .allMatch(reference -> service.find(reference).orElseThrow().status() != Operation.Status.PENDING));

        assertThat(settlements.file(settlements.closeDay().id()).orElseThrow())
                .contains(normal.id() + ",n,CHARGE,5000,SETTLED")
                .contains(reversed.id() + ",r,PAYOUT,5097,REVERSED")
                .contains(wrong.id() + ",w,CHARGE,4996,SETTLED")
                .doesNotContain(declined.id().toString(), late.id().toString());
        assertThat(settlements.file(settlements.closeDay().id()).orElseThrow())
                .isEqualTo(SettlementService.HEADER + "\n" + late.id() + ",l,CHARGE,5095,SETTLED\n");
    }
}
