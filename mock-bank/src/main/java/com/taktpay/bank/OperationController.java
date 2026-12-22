package com.taktpay.bank;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1")
class OperationController {

    record CreateRequest(String reference, long amountPaise, String webhookUrl) {}

    private final OperationService service;

    OperationController(OperationService service) {
        this.service = service;
    }

    @PostMapping("/charges")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Operation charge(@RequestBody CreateRequest request) {
        return service.create(Operation.Kind.CHARGE, request);
    }

    @PostMapping("/payouts")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Operation payout(@RequestBody CreateRequest request) {
        return service.create(Operation.Kind.PAYOUT, request);
    }

    @GetMapping("/operations/{reference}")
    ResponseEntity<Operation> get(@PathVariable String reference) {
        return ResponseEntity.of(service.find(reference));
    }
}
