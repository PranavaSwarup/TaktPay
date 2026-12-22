package com.taktpay.payment.bank;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.HttpClientErrorException;

/**
 * Stops calling the bank for a while when the bank is clearly in trouble.
 *
 * <pre>
 * CLOSED ----- half of the last 10 calls failed or were slow -----> OPEN
 *   ^                                                                | 15 seconds
 *   +---- 3 test calls went well ---- HALF_OPEN <--------------------+
 *                                         +---- they failed -------> OPEN again
 * </pre>
 *
 * <p>Without it, every call to a dead bank waits up to 5 seconds for nothing, and a queue of such calls builds up
 * in our memory. It also gives a struggling bank a pause instead of more work.
 *
 * <p>No payment is lost while it is open. The payment stays "waiting for the bank" in our database, and
 * {@link RecoveryJob} picks it up when the bank is back.
 */
@Configuration
class CircuitBreakerConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CircuitBreakerConfiguration.class);

    @Bean
    CircuitBreaker bankCircuitBreaker(@Value("${taktpay.bank.circuit-open-for}") Duration openFor,
                                      MeterRegistry metrics) {
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(config(openFor));
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(metrics);
        CircuitBreaker breaker = registry.circuitBreaker("bank");
        breaker.getEventPublisher().onStateTransition(
                event -> log.warn("Bank circuit breaker: {}", event.getStateTransition()));
        return breaker;
    }

    static CircuitBreakerConfig config(Duration openFor) {
        return CircuitBreakerConfig.custom()
                .slidingWindowType(SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5) // one failure out of one call proves nothing
                .failureRateThreshold(50)
                .slowCallDurationThreshold(Duration.ofSeconds(2))
                .slowCallRateThreshold(50)
                .waitDurationInOpenState(openFor)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .permittedNumberOfCallsInHalfOpenState(3)
                // "404 not found" or "400 bad request" is a healthy bank answering us. Only count real trouble.
                .ignoreExceptions(HttpClientErrorException.class)
                .build();
    }
}
