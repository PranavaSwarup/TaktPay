package com.taktpay.gateway;

import java.net.InetSocketAddress;
import java.security.Principal;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

/**
 * Decides whose bucket a request counts against. The limiter itself is a token bucket: every request takes
 * a token, tokens refill at a steady rate, and an empty bucket means "429 Too Many Requests". The buckets are
 * in Redis so that several gateways share them, and a Lua script makes "check and take" one atomic step.
 */
@Configuration
class RateLimitConfig {

    /** One bucket per user, or per IP address for people who aren't logged in. */
    @Bean
    KeyResolver rateLimitKey() {
        return exchange -> exchange.getPrincipal()
                .map(Principal::getName) // the token's "sub" claim, which is the user id
                .map(userId -> "user:" + userId)
                .switchIfEmpty(Mono.fromSupplier(() -> {
                    InetSocketAddress address = exchange.getRequest().getRemoteAddress();
                    return "ip:" + (address == null ? "unknown" : address.getAddress().getHostAddress());
                }));
    }
}
