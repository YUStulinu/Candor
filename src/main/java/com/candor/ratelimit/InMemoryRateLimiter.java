package com.candor.ratelimit;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import com.candor.config.CandorProperties.RateLimits.Policy;

/**
 * Token buckets in this instance's memory: no I/O, so it can sit in front of
 * every API call. With several instances each one counts on its own, which is
 * fine for a coarse "no client hammers the API" limit, but not for limits that
 * guard security or money — those use {@link PostgresRateLimiter}.
 */
public class InMemoryRateLimiter implements RateLimiter {

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final LongSupplier nanoTime;

    public InMemoryRateLimiter() {
        this(System::nanoTime);
    }

    InMemoryRateLimiter(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
    }

    @Override
    public Decision tryConsume(String key, Policy policy) {
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(policy.capacity(), nanoTime.getAsLong()));
        return bucket.take(policy, nanoTime.getAsLong());
    }

    /** Drops buckets that have been idle long enough to be full again; they would be recreated identical. */
    public int evictIdle(Policy policy) {
        long now = nanoTime.getAsLong();
        long idleNanos = policy.period().toNanos();
        int before = buckets.size();
        buckets.entrySet().removeIf(e -> e.getValue().idleFor(now) >= idleNanos);
        return before - buckets.size();
    }

    int size() {
        return buckets.size();
    }

    private static final class Bucket {
        private double tokens;
        private long lastRefill;

        Bucket(double tokens, long now) {
            this.tokens = tokens;
            this.lastRefill = now;
        }

        synchronized Decision take(Policy policy, long now) {
            double elapsedSeconds = (now - lastRefill) / 1_000_000_000.0;
            tokens = Math.min(policy.capacity(), tokens + elapsedSeconds * policy.refillPerSecond());
            lastRefill = now;
            if (tokens >= 1) {
                tokens -= 1;
                return Decision.allow(tokens);
            }
            return Decision.deny(tokens, policy);
        }

        synchronized long idleFor(long now) {
            return now - lastRefill;
        }
    }
}
