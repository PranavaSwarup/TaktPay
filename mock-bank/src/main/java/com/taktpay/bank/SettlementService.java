package com.taktpay.bank;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Writes the settlement files. Banks send one per day: a list of all the money that really moved. Customers
 * compare it with their own records, because a webhook can get lost and the bank can change its mind.
 */
@Service
class SettlementService {

    /** @param closedAt what finished before this moment should be in this file or an earlier one */
    record Batch(String id, Instant closedAt) {}

    static final String HEADER = "bank_tx_id,reference,kind,amount_paise,status";

    private final Map<Batch, String> files = new LinkedHashMap<>();
    private List<Operation> openOperations = new ArrayList<>();
    private List<Operation> lateOperations = new ArrayList<>();

    synchronized void add(Operation operation) {
        if (operation.has(Mishap.ONE_FILE_LATE)) {
            lateOperations.add(operation);
        } else {
            openOperations.add(operation);
        }
    }

    /** Ends the bank's day: what happened since the last file becomes a new file, which never changes again. */
    @Scheduled(cron = "0 0 0 * * *")
    synchronized Batch closeDay() {
        Instant now = Instant.now();
        Batch batch = new Batch(now.toString().replace(':', '-'), now);

        StringBuilder csv = new StringBuilder(HEADER).append('\n');
        openOperations.forEach(operation -> csv.append(toLine(operation)).append('\n'));
        files.put(batch, csv.toString());

        openOperations = lateOperations; // these missed this file, so they go into the next one
        lateOperations = new ArrayList<>();
        return batch;
    }

    synchronized List<Batch> batches() {
        return List.copyOf(files.keySet());
    }

    synchronized Optional<String> file(String batchId) {
        return files.entrySet().stream()
                .filter(file -> file.getKey().id().equals(batchId))
                .map(Map.Entry::getValue)
                .findFirst();
    }

    private static String toLine(Operation operation) {
        long amount = operation.has(Mishap.WRONG_AMOUNT_IN_FILE)
                ? operation.amountPaise() - 100 : operation.amountPaise();
        String status = operation.has(Mishap.REVERSED_LATER) ? "REVERSED" : "SETTLED";
        return String.join(",", operation.id().toString(), operation.reference(), operation.kind().name(),
                Long.toString(amount), status);
    }
}
