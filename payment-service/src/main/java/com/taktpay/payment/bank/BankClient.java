package com.taktpay.payment.bank;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Calls the bank over HTTP. Creating the same reference twice is safe, because the bank returns the first
 * operation again. That is what allows us to retry when we don't know if an earlier call arrived.
 *
 * <p>Every call goes through a circuit breaker, see {@link CircuitBreakerConfiguration}. While it is open, all methods
 * here throw {@link CallNotPermittedException} at once.
 */
@Component
@EnableConfigurationProperties(BankProperties.class)
public class BankClient {

    private record CreateRequest(UUID reference, long amountPaise, String webhookUrl) {}

    private final RestClient http;
    private final BankProperties properties;
    private final CircuitBreaker circuitBreaker;

    public BankClient(RestClient.Builder builder, BankProperties properties, CircuitBreaker bankCircuitBreaker) {
        this.http = builder.baseUrl(properties.url()).build();
        this.properties = properties;
        this.circuitBreaker = bankCircuitBreaker;
    }

    /** True while we have given up on the bank for a moment, so asking it anything is pointless. */
    public boolean isCircuitOpen() {
        return circuitBreaker.getState() == CircuitBreaker.State.OPEN;
    }

    public BankOperation createCharge(UUID topUpId, long amountPaise) {
        return create("/v1/charges", topUpId, amountPaise);
    }

    public BankOperation createPayout(UUID withdrawalId, long amountPaise) {
        return create("/v1/payouts", withdrawalId, amountPaise);
    }

    /** Empty means the bank has never heard of this reference, so our create call never arrived. */
    public Optional<BankOperation> find(UUID reference) {
        try {
            return Optional.ofNullable(circuitBreaker.executeSupplier(() -> http.get()
                    .uri("/v1/operations/{reference}", reference)
                    .retrieve()
                    .body(BankOperation.class)));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    /** Every settlement file the bank has published, oldest first. */
    public List<SettlementBatch> settlementBatches() {
        SettlementBatch[] batches = circuitBreaker.executeSupplier(() -> http.get()
                .uri("/v1/settlements")
                .retrieve()
                .body(SettlementBatch[].class));
        return List.of(batches);
    }

    /** One settlement file, as CSV text. */
    public String settlementFile(String batchId) {
        return circuitBreaker.executeSupplier(() -> http.get()
                .uri("/v1/settlements/{batchId}", batchId)
                .retrieve()
                .body(String.class));
    }

    private BankOperation create(String path, UUID reference, long amountPaise) {
        return circuitBreaker.executeSupplier(() -> http.post()
                .uri(path)
                .body(new CreateRequest(reference, amountPaise, properties.webhookUrl()))
                .retrieve()
                .body(BankOperation.class));
    }
}
