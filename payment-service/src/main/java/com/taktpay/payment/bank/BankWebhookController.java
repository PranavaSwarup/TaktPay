package com.taktpay.payment.bank;

import com.taktpay.common.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** The bank calls this when a charge or payout has finished. */
@RestController
class BankWebhookController {

    private final WebhookSignature signature;
    private final BankResultHandler resultHandler;
    private final JsonMapper json;

    BankWebhookController(WebhookSignature signature, BankResultHandler resultHandler, JsonMapper json) {
        this.signature = signature;
        this.resultHandler = resultHandler;
        this.json = json;
    }

    /** Takes raw bytes, because the signature covers the exact bytes and re-written JSON could differ. */
    @PostMapping("/api/webhooks/bank")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void receive(@RequestBody byte[] rawBody,
                 @RequestHeader(name = "X-Bank-Signature", required = false) String header) {
        if (!signature.isValid(rawBody, header)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_SIGNATURE", "The webhook signature is wrong");
        }
        resultHandler.handle(json.readValue(rawBody, BankOperation.class));
    }
}
