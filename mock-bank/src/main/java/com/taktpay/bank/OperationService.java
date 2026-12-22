package com.taktpay.bank;

import com.taktpay.bank.OperationController.CreateRequest;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Keeps operations in memory and finishes each one after a short wait. A restart forgets everything. */
@Service
class OperationService {

    private final Map<String, Operation> operations = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler;
    private final WebhookSender webhooks;
    private final Duration processingTime;

    OperationService(ScheduledExecutorService scheduler, WebhookSender webhooks,
                     @Value("${bank.processing-time}") Duration processingTime) {
        this.scheduler = scheduler;
        this.webhooks = webhooks;
        this.processingTime = processingTime;
    }

    /** The same reference returns the first operation again, so a retry never moves money twice. */
    Operation create(Operation.Kind kind, CreateRequest request) {
        Operation created = new Operation(UUID.randomUUID(), request.reference(), kind,
                Operation.Status.PENDING, null);
        // putIfAbsent is atomic: of two calls at the same moment, only one gets null back.
        Operation existing = operations.putIfAbsent(request.reference(), created);
        if (existing != null) {
            return existing;
        }
        scheduler.schedule(() -> finish(created, request), processingTime.toMillis(), TimeUnit.MILLISECONDS);
        return created;
    }

    Optional<Operation> find(String reference) {
        return Optional.ofNullable(operations.get(reference));
    }

    private void finish(Operation operation, CreateRequest request) {
        boolean fails = request.amountPaise() % 100 == 99; // lets a demo choose a failure
        Operation finished = fails
                ? operation.finishedAs(Operation.Status.FAILED, "Declined by the bank")
                : operation.finishedAs(Operation.Status.SUCCEEDED, null);
        operations.put(operation.reference(), finished);
        webhooks.send(request.webhookUrl(), finished);
    }
}
