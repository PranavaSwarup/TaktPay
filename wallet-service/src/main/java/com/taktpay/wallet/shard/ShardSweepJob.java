package com.taktpay.wallet.shard;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ShardSweepJob {

    private final WalletShards shards;

    ShardSweepJob(WalletShards shards) {
        this.shards = shards;
    }

    /** Keeps the shards nearly empty, so that spending from a split wallet rarely has to wait for a sweep. */
    @Scheduled(fixedDelayString = "${taktpay.shard-sweep-every}")
    void sweep() {
        shards.sweepAll();
    }
}
