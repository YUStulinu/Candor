package com.candor.ratelimit;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.candor.config.CandorProperties.RateLimits.Policy;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryRateLimiterTest {

    private final AtomicLong now = new AtomicLong();
    private final InMemoryRateLimiter limiter = new InMemoryRateLimiter(now::get);
    private final Policy fivePerMinute = new Policy(5, Duration.ofMinutes(1));

    @Test
    void allowsABurstUpToCapacityThenRefuses() {
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.tryConsume("k", fivePerMinute).allowed()).isTrue();
        }
        RateLimiter.Decision refused = limiter.tryConsume("k", fivePerMinute);

        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfter()).isEqualTo(Duration.ofSeconds(12)); // one token every 12 s
    }

    @Test
    void refillsOverTime() {
        for (int i = 0; i < 5; i++) {
            limiter.tryConsume("k", fivePerMinute);
        }
        now.addAndGet(Duration.ofSeconds(12).toNanos());

        assertThat(limiter.tryConsume("k", fivePerMinute).allowed()).isTrue();
        assertThat(limiter.tryConsume("k", fivePerMinute).allowed()).isFalse();
    }

    @Test
    void keysAreIndependent() {
        for (int i = 0; i < 5; i++) {
            limiter.tryConsume("a", fivePerMinute);
        }
        assertThat(limiter.tryConsume("b", fivePerMinute).allowed()).isTrue();
    }

    @Test
    void neverAllowsMoreThanCapacityUnderConcurrency() throws InterruptedException {
        AtomicInteger allowed = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 200; i++) {
                pool.execute(() -> {
                    if (limiter.tryConsume("shared", fivePerMinute).allowed()) {
                        allowed.incrementAndGet();
                    }
                });
            }
        }
        assertThat(allowed).hasValue(5);
    }

    @Test
    void evictsIdleBuckets() {
        limiter.tryConsume("k", fivePerMinute);
        now.addAndGet(Duration.ofMinutes(2).toNanos());

        assertThat(limiter.evictIdle(fivePerMinute)).isEqualTo(1);
        assertThat(limiter.size()).isZero();
    }
}
