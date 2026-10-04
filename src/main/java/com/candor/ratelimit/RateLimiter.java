package com.candor.ratelimit;

import java.time.Duration;

import com.candor.config.CandorProperties.RateLimits.Policy;

/**
 * A token bucket per key: a bucket holds up to {@code capacity} tokens and
 * refills at {@code capacity / period}. Each request takes one token; with
 * none left, the request is refused and told how long until the next token.
 * Bursts up to the capacity are allowed, the sustained rate is bounded.
 */
public interface RateLimiter {

    Decision tryConsume(String key, Policy policy);

    record Decision(boolean allowed, int remaining, Duration retryAfter) {

        static Decision allow(double tokensLeft) {
            return new Decision(true, (int) Math.floor(tokensLeft), Duration.ZERO);
        }

        static Decision deny(double tokens, Policy policy) {
            double missing = Math.max(0, 1 - tokens);
            long millis = (long) Math.ceil(missing / policy.refillPerSecond() * 1000);
            return new Decision(false, 0, Duration.ofMillis(Math.max(millis, 1000)));
        }
    }
}
