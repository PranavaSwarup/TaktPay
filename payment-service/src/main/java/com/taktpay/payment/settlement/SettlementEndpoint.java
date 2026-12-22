package com.taktpay.payment.settlement;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.stereotype.Component;

/**
 * For the people who run TaktPay, not for users. The gateway doesn't forward /actuator, so only someone on the
 * server itself can call this.
 *
 * <pre>
 * GET  /actuator/settlement                    the latest files, and what is still open
 * POST /actuator/settlement                    compare new files now instead of at 01:00
 * POST /actuator/settlement/{id} {"note": ".."}  a person has dealt with this difference
 * </pre>
 */
@Component
@Endpoint(id = "settlement")
class SettlementEndpoint {

    record Report(List<SettlementRun> latestRuns, List<Difference> open) {}

    private final SettlementService settlement;

    SettlementEndpoint(SettlementService settlement) {
        this.settlement = settlement;
    }

    @ReadOperation
    public Report report() {
        return new Report(settlement.latestRuns(), settlement.openDifferences());
    }

    @WriteOperation
    public List<SettlementRun> compareNow() {
        return settlement.compareNewFiles();
    }

    @WriteOperation
    public Map<String, Boolean> resolve(@Selector UUID id, String note) {
        return Map.of("resolved", settlement.resolve(id, note));
    }
}
