package com.taktpay.wallet.reconciliation;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Runs the audit on a timer and on request. The report has totals only, nothing about any one user. */
@RestController
class ReconciliationController {

    private final ReconciliationService reconciliation;

    ReconciliationController(ReconciliationService reconciliation) {
        this.reconciliation = reconciliation;
    }

    @GetMapping("/api/wallet/reconciliation")
    ReconciliationReport check() {
        return reconciliation.run();
    }

    @Scheduled(fixedDelayString = "${taktpay.reconciliation-interval-ms}")
    void checkRegularly() {
        reconciliation.run();
    }
}
