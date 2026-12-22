package com.taktpay.wallet.transfer;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ReviewTimeoutJob {

    private final TransferService transfers;

    ReviewTimeoutJob(TransferService transfers) {
        this.transfers = transfers;
    }

    /** One transaction per transfer, so a problem with one doesn't undo the others. */
    @Scheduled(fixedDelay = 60_000)
    void refundOverdueReviews() {
        transfers.findOverdueReviews().forEach(transfers::expireReview);
    }
}
