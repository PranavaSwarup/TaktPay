package com.taktpay.bank;

import com.taktpay.bank.OperationController.CreateRequest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Keeps operations in memory and finishes each one after a short wait. */
@Service
class OperationService {

    private final Map<String, Operation> operations = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler;
    private final WebhookSender webhooks;
    private final SettlementService settlements;
    private final Duration processingTime;

    OperationService(ScheduledExecutorService scheduler, WebhookSender webhooks,
                     SettlementService settlements, @Value("${bank.processing-time}") Duration processingTime) {
        this.scheduler = scheduler;
        this.webhooks = webhooks;
        this.settlements = settlements;
        this.processingTime = processingTime;
    }

    /** The same reference returns the first operation again, so a retry never moves money twice. */
    Operation create(Operation.Kind kind, CreateRequest request) {
        Operation created = new Operation(UUID.randomUUID(), request.reference(), kind,
                request.amountPaise(), Operation.Status.PENDING, null);
        // putIfAbsent is atomic: of two calls at the same moment, only one gets null back.
        Operation existing = operations.putIfAbsent(request.reference(), created);
        if (existing != null) {
            return existing;
        }
        scheduler.schedule(() -> finish(created, request.webhookUrl()), processingTime.toMillis(), TimeUnit.MILLISECONDS);
        return created;
    }

    Optional<Operation> find(String reference) {
        return Optional.ofNullable(operations.get(reference));
    }

    /** Operations that were still PENDING are left out. After a restart our customers simply ask for them again. */
    List<Operation> finished() {
        return operations.values().stream()
                .filter(operation -> operation.status() != Operation.Status.PENDING).toList();
    }

    void restore(List<Operation> saved) {
        saved.forEach(operation -> operations.put(operation.reference(), operation));
    }

    private void finish(Operation operation, String webhookUrl) {
        Operation finished = operation.has(Mishap.DECLINED)
                ? operation.finishedAs(Operation.Status.FAILED, "Declined by the bank")
                : operation.finishedAs(Operation.Status.SUCCEEDED, null);
        if (finished.status() == Operation.Status.SUCCEEDED) {
            settlements.add(finished);
        }
        operations.put(operation.reference(), finished);
        if (!finished.has(Mishap.WEBHOOK_LOST)) {
            webhooks.send(webhookUrl, finished);
        }
    }
}
