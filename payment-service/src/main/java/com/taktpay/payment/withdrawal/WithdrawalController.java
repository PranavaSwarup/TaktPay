package com.taktpay.payment.withdrawal;

import com.taktpay.common.security.CurrentUser;
import com.taktpay.payment.PaymentRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/withdrawals")
class WithdrawalController {

    record WithdrawalResponse(UUID id, long amountPaise, Withdrawal.Status status, String failureReason, Instant createdAt) {

        static WithdrawalResponse from(Withdrawal withdrawal) {
            return new WithdrawalResponse(withdrawal.getId(), withdrawal.getAmountPaise(), withdrawal.getStatus(),
                    withdrawal.getFailureReason(), withdrawal.getCreatedAt());
        }
    }

    private final WithdrawalService service;

    WithdrawalController(WithdrawalService service) {
        this.service = service;
    }

    /** 202 Accepted means "started, not finished". The client asks for the status with the GET below. */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    WithdrawalResponse start(@AuthenticationPrincipal Jwt jwt,
                   @RequestHeader("Idempotency-Key") String idempotencyKey,
                   @Valid @RequestBody PaymentRequest request) {
        return WithdrawalResponse.from(
                service.start(CurrentUser.from(jwt).id(), idempotencyKey, request.amountPaise()));
    }

    @GetMapping("/{id}")
    WithdrawalResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return WithdrawalResponse.from(service.get(CurrentUser.from(jwt).id(), id));
    }
}
