package com.taktpay.wallet.transfer;

import com.taktpay.common.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/transfers")
class TransferController {

    record SendRequest(@NotBlank String toHandle,
                       @Positive @Max(100_000_000_00L) long amountPaise,
                       @Size(max = 140) String note) {}

    record TransferResponse(UUID id, String senderHandle, String receiverHandle, long amountPaise, String note,
                            TransferStatus status, String failureReason, Instant createdAt) {

        static TransferResponse from(Transfer t) {
            return new TransferResponse(t.getId(), t.getSenderHandle(), t.getReceiverHandle(), t.getAmountPaise(),
                    t.getNote(), t.getStatus(), t.getFailureReason(), t.getCreatedAt());
        }
    }

    private final TransferService transfers;

    TransferController(TransferService transfers) {
        this.transfers = transfers;
    }

    @PostMapping
    ResponseEntity<TransferResponse> send(@AuthenticationPrincipal Jwt jwt,
                                          @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String key,
                                          @Valid @RequestBody SendRequest request) {
        Transfer transfer = transfers.send(CurrentUser.from(jwt).id(), request.toHandle(),
                request.amountPaise(), request.note(), key);
        // 202 Accepted means "I took your request, but it isn't finished yet".
        HttpStatus status = transfer.getStatus() == TransferStatus.PENDING_REVIEW
                ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(TransferResponse.from(transfer));
    }

    @GetMapping("/{id}")
    TransferResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return TransferResponse.from(transfers.find(id, CurrentUser.from(jwt).id()));
    }

    @GetMapping
    List<TransferResponse> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "20") int limit) {
        return transfers.findLatest(CurrentUser.from(jwt).id(), Math.clamp(limit, 1, 100)).stream()
                .map(TransferResponse::from).toList();
    }
}
