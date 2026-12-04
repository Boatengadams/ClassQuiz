package com.quiz.common;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Per-user rate limits (Bucket4j, in memory). Keys are a user id, an email or a session id, never an IP
 * address: hundreds of students share one campus IP.
 */
@Component
public class RateLimiter {

    /** At most {@code capacity} calls per {@code period}, refilled gradually. */
    public record Limit(String name, long capacity, Duration period) {
    }

    /** Longer than any limit's period, so a bucket is only dropped once it would be full again anyway. */
    static final Duration IDLE = Duration.ofHours(2);
    /** Hard cap on tracked keys, so made-up emails can't grow memory without bound. */
    static final long MAX_KEYS = 200_000;

    private final Cache<String, Bucket> buckets = Caffeine.newBuilder()
            .expireAfterAccess(IDLE)
            .maximumSize(MAX_KEYS)
            .build();

    /** Uses one call of {@code limit} for {@code userKey}, or throws 429 {@code rate_limited}. */
    public void check(Limit limit, String userKey) {
        if (limit.period().compareTo(IDLE) > 0) {
            throw new IllegalArgumentException("limit period longer than the idle expiry");
        }
        Bucket bucket = buckets.get(limit.name() + ":" + userKey, k -> Bucket.builder()
                .addLimit(l -> l.capacity(limit.capacity()).refillGreedy(limit.capacity(), limit.period()))
                .build());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            long seconds = Math.max(1, TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()) + 1);
            throw ApiException.rateLimited(seconds);
        }
    }
}
