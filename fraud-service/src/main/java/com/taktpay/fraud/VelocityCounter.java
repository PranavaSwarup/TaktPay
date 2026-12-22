package com.taktpay.fraud;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Counts a sender's transfers in the last 60 seconds: a sliding window in a Redis sorted set.
 *
 * <p>Each transfer is a member and its time is the score. Dropping old scores and counting the rest gives
 * the exact number. A plain counter reset every minute would miss a burst that crosses the reset.
 *
 * <p>The member is the transfer id, so recording the same transfer twice still counts once.
 */
@Component
public class VelocityCounter {

    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final StringRedisTemplate redis;

    VelocityCounter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    void record(UUID senderId, UUID transferId) {
        String key = key(senderId);
        redis.opsForZSet().add(key, transferId.toString(), Instant.now().toEpochMilli());
        redis.expire(key, WINDOW); // an idle sender's key deletes itself
    }

    public long countLastMinute(UUID senderId) {
        String key = key(senderId);
        long windowStart = Instant.now().minus(WINDOW).toEpochMilli();
        redis.opsForZSet().removeRangeByScore(key, 0, windowStart);
        Long count = redis.opsForZSet().zCard(key);
        return count == null ? 0 : count;
    }

    private static String key(UUID senderId) {
        return "velocity:" + senderId;
    }
}
