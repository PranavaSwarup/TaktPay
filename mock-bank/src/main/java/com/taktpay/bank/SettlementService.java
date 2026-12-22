package com.taktpay.bank;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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

    record SettlementFile(Batch batch, String csv) {}

    /** Everything this class remembers. {@link StateFile} saves it. */
    record State(List<SettlementFile> files, List<Operation> open, List<Operation> late) {}

    static final String HEADER = "bank_tx_id,reference,kind,amount_paise,status";

    private final List<SettlementFile> files = new ArrayList<>();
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
        files.add(new SettlementFile(batch, csv.toString()));

        openOperations = lateOperations; // these missed this file, so they go into the next one
        lateOperations = new ArrayList<>();
        return batch;
    }

    synchronized List<Batch> batches() {
        return files.stream().map(SettlementFile::batch).toList();
    }

    synchronized Optional<String> file(String batchId) {
        return files.stream()
                .filter(file -> file.batch().id().equals(batchId))
                .map(SettlementFile::csv)
                .findFirst();
    }

    synchronized State state() {
        return new State(List.copyOf(files), List.copyOf(openOperations), List.copyOf(lateOperations));
    }

    synchronized void restore(State saved) {
        files.addAll(saved.files());
        openOperations.addAll(saved.open());
        lateOperations.addAll(saved.late());
    }

    private static String toLine(Operation operation) {
        long amount = operation.has(Mishap.WRONG_AMOUNT_IN_FILE)
                ? operation.amountPaise() - 100 : operation.amountPaise();
        String status = operation.has(Mishap.REVERSED_LATER) ? "REVERSED" : "SETTLED";
        return String.join(",", operation.id().toString(), operation.reference(), operation.kind().name(),
                Long.toString(amount), status);
    }
}
