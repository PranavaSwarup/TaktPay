package com.taktpay.wallet.shard;

import com.taktpay.wallet.shard.WalletShards.Shard;
import java.util.List;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.stereotype.Component;

/**
 * GET /actuator/shards/{handle} shows the shards of a wallet. POST with {"count": 16} splits it. Splitting is our
 * decision and not the user's, so it isn't in the public API: the gateway doesn't forward /actuator.
 */
@Component
@Endpoint(id = "shards")
class ShardsEndpoint {

    private final WalletShards shards;

    ShardsEndpoint(WalletShards shards) {
        this.shards = shards;
    }

    @ReadOperation
    public List<Shard> list(@Selector String handle) {
        return shards.list(handle);
    }

    @WriteOperation
    public List<Shard> split(@Selector String handle, int count) {
        shards.split(handle, count);
        return shards.list(handle);
    }
}
