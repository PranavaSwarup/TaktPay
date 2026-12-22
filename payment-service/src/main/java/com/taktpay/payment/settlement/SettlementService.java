package com.taktpay.payment.settlement;

import com.taktpay.payment.bank.BankClient;
import com.taktpay.payment.bank.BankOperation;
import com.taktpay.payment.bank.BankResultHandler;
import com.taktpay.payment.bank.SettlementBatch;
import com.taktpay.payment.settlement.Difference.Status;
import com.taktpay.payment.settlement.Difference.Type;
import com.taktpay.payment.settlement.SettlementRepository.Pair;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Bank reconciliation: compares our payments with the bank's daily settlement file.
 *
 * <p>The audit in wallet-service proves that our own books add up. It can't notice that the bank sees things
 * differently: books can add up perfectly and still describe money that never arrived. Only the file shows that.
 *
 * <p>The rule for repairs: we finish a payment ourselves only when the bank confirms what we were waiting for
 * anyway. As soon as someone could lose money, we change nothing and ask a person.
 *
 * <p>A crash in the middle is harmless. A file only counts as done after its last step, and every step can be
 * repeated without doing anything twice.
 */
@Service
public class SettlementService {

    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);

    private final BankClient bank;
    private final BankResultHandler resultHandler;
    private final SettlementRepository repository;
    private final MeterRegistry metrics;

    SettlementService(BankClient bank, BankResultHandler resultHandler, SettlementRepository repository,
                      MeterRegistry metrics) {
        this.bank = bank;
        this.resultHandler = resultHandler;
        this.repository = repository;
        this.metrics = metrics;
        Gauge.builder("taktpay.settlement.needs.review", repository, SettlementRepository::countNeedsReview)
                .register(metrics);
    }

    /** Handles every file we haven't handled yet, oldest first. So a day when we were down is caught up later. */
    @Scheduled(cron = "${taktpay.settlement.check-at}")
    public synchronized List<SettlementRun> compareNewFiles() {
        List<SettlementRun> runs = new ArrayList<>();
        for (SettlementBatch batch : bank.settlementBatches()) {
            if (!repository.isDone(batch.id())) {
                runs.add(compare(batch));
            }
        }
        return runs;
    }

    private SettlementRun compare(SettlementBatch batch) {
        List<SettlementLine> lines = SettlementLine.parseFile(bank.settlementFile(batch.id()));
        repository.saveLines(batch.id(), lines);

        int differences = 0;
        for (Pair pair : repository.findLinesThatDisagree(batch.id())) {
            if (handle(batch.id(), pair)) {
                differences++;
            }
        }
        repository.closeThoseThatArrived(batch.id());
        repository.escalateStillMissing(batch.id());
        differences += repository.recordMissingFromFile(batch);

        SettlementRun run = new SettlementRun(batch.id(), batch.closedAt(), lines.size(), differences, Instant.now());
        repository.saveRun(run);
        log.info("Compared the bank's file: {}", run);
        return run;
    }

    /** Decides what one difference is, and what to do about it. */
    private boolean handle(String batchId, Pair pair) {
        if (pair.ourStatus() == null || pair.ourStatus().equals("FAILED")) {
            return needsReview(batchId, pair, Type.NOT_IN_OUR_RECORDS);
        }
        if (pair.bankStatus() == SettlementLine.Status.REVERSED) {
            return needsReview(batchId, pair, Type.REVERSED_BY_BANK);
        }
        if (pair.ourAmountPaise() != pair.bankAmountPaise()) {
            return needsReview(batchId, pair, Type.WRONG_AMOUNT);
        }
        return finishMissedPayment(batchId, pair);
    }

    /**
     * We are still waiting, but the file says the money moved. Before we believe the file, we ask the bank about
     * this one payment. Then it goes through the same code as a webhook, which ignores repeats.
     */
    private boolean finishMissedPayment(String batchId, Pair pair) {
        Optional<BankOperation> operation = bank.find(pair.reference());
        boolean confirmed = operation.isPresent()
                && operation.get().status() == BankOperation.Status.SUCCEEDED;
        if (!confirmed) {
            return needsReview(batchId, pair, Type.MISSED_WEBHOOK);
        }
        resultHandler.handle(operation.get());
        return record(batchId, pair, Type.MISSED_WEBHOOK, Status.FIXED_AUTOMATICALLY, "The bank confirmed it");
    }

    private boolean needsReview(String batchId, Pair pair, Type type) {
        return record(batchId, pair, type, Status.NEEDS_REVIEW, null);
    }

    private boolean record(String batchId, Pair pair, Type type, Status status, String note) {
        boolean isNew = repository.record(batchId, pair, type, status, note);
        if (isNew) {
            log.warn("We and the bank disagree about {}: {}, {}", pair.reference(), type, status);
            metrics.counter("taktpay.settlement.differences", "type", type.name()).increment();
        }
        return isNew;
    }

    public List<SettlementRun> latestRuns() {
        return repository.findLatestRuns();
    }

    public List<Difference> openDifferences() {
        return repository.findOpen();
    }

    /** Writes down what a person decided. It moves no money: that needs its own top-up, withdrawal or bank call. */
    public boolean resolve(UUID differenceId, String note) {
        return repository.resolve(differenceId, note);
    }
}
