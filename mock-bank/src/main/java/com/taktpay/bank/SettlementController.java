package com.taktpay.bank;

import com.taktpay.bank.SettlementService.Batch;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/settlements")
class SettlementController {

    private final SettlementService settlements;

    SettlementController(SettlementService settlements) {
        this.settlements = settlements;
    }

    @GetMapping
    List<Batch> list() {
        return settlements.batches();
    }

    @GetMapping(path = "/{batchId}", produces = "text/csv")
    ResponseEntity<String> download(@PathVariable String batchId) {
        return ResponseEntity.of(settlements.file(batchId));
    }

    /** A real bank has no such button. It ends the day now, so a demo doesn't have to wait until midnight. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Batch closeDayNow() {
        return settlements.closeDay();
    }
}
