package com.taktpay.payment.bank;

import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Calls the bank over HTTP. Creating the same reference twice is safe, because the bank returns the first
 * operation again. That is what allows us to retry when we don't know if an earlier call arrived.
 */
@Component
@EnableConfigurationProperties(BankProperties.class)
public class BankClient {

    private record CreateRequest(UUID reference, long amountPaise, String webhookUrl) {}

    private final RestClient http;
    private final BankProperties properties;

    public BankClient(RestClient.Builder builder, BankProperties properties) {
        this.http = builder.baseUrl(properties.url()).build();
        this.properties = properties;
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
            return Optional.ofNullable(http.get()
                    .uri("/v1/operations/{reference}", reference)
                    .retrieve()
                    .body(BankOperation.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    private BankOperation create(String path, UUID reference, long amountPaise) {
        return http.post()
                .uri(path)
                .body(new CreateRequest(reference, amountPaise, properties.webhookUrl()))
                .retrieve()
                .body(BankOperation.class);
    }
}
