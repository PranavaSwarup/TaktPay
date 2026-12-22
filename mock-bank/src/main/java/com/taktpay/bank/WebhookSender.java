package com.taktpay.bank;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

/** Tells the customer's server that an operation finished, and keeps trying until it answers with a 2xx. */
@Component
class WebhookSender {

    private static final Logger log = LoggerFactory.getLogger(WebhookSender.class);
    private static final int MAX_ATTEMPTS = 10;

    private final RestClient http;
    private final JsonMapper json;
    private final ScheduledExecutorService scheduler;
    private final String secret;
    private final int duplicatePercent;

    WebhookSender(RestClient.Builder builder, JsonMapper json, ScheduledExecutorService scheduler,
                  @Value("${bank.webhook-secret}") String secret,
                  @Value("${bank.duplicate-percent}") int duplicatePercent) {
        this.http = builder.build();
        this.json = json;
        this.scheduler = scheduler;
        this.secret = secret;
        this.duplicatePercent = duplicatePercent;
    }

    void send(String url, Operation operation) {
        byte[] body = json.writeValueAsBytes(operation);
        deliver(url, body, 1);
        if (ThreadLocalRandom.current().nextInt(100) < duplicatePercent) {
            deliver(url, body, 1);
        }
    }

    private void deliver(String url, byte[] body, int attempt) {
        try {
            http.post().uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Bank-Signature", sign(body))
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException | IllegalArgumentException e) {
            if (attempt == MAX_ATTEMPTS) {
                log.warn("Giving up on webhook to {}: {}", url, e.getMessage());
                return;
            }
            long waitSeconds = Math.min(30, 1L << (attempt - 1)); // 1, 2, 4, 8, 16, 30, 30, ...
            log.info("Webhook to {} failed, trying again in {}s: {}", url, waitSeconds, e.getMessage());
            scheduler.schedule(() -> deliver(url, body, attempt + 1), waitSeconds, TimeUnit.SECONDS);
        }
    }

    private String sign(byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Java must support HmacSHA256", e);
        }
    }

    @Configuration
    static class SchedulerConfig {

        /** Many threads, so one slow customer server doesn't delay the webhooks of the others. */
        @Bean(destroyMethod = "shutdownNow")
        ScheduledExecutorService bankScheduler() {
            return Executors.newScheduledThreadPool(16);
        }
    }
}
