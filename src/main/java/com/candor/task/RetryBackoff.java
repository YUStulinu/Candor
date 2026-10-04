package com.candor.task;

import java.time.Duration;
import java.util.random.RandomGenerator;

/**
 * Exponential back-off with jitter: 5s, 10s, 20s... up to a ceiling, each
 * randomized between half and the full value. The jitter keeps many tasks
 * that failed together (one rate-limit spike) from all retrying in the same
 * second and causing the next spike. A server's Retry-After hint is honoured
 * when it asks for longer.
 */
public class RetryBackoff {

    private static final Duration MAX_HINT = Duration.ofMinutes(10);

    private final Duration base;
    private final Duration max;
    private final RandomGenerator random;

    public RetryBackoff(Duration base, Duration max, RandomGenerator random) {
        this.base = base;
        this.max = max;
        this.random = random;
    }

    /** Delay before the next attempt, given the attempt that just failed (1-based). */
    public Duration delayAfter(int failedAttempt, Duration serverHint) {
        int exponent = Math.min(Math.max(failedAttempt - 1, 0), 20);
        long ceiling = Math.min(max.toMillis(), base.toMillis() << exponent);
        long half = ceiling / 2;
        long delay = half + random.nextLong(ceiling - half + 1);
        if (serverHint != null) {
            delay = Math.max(delay, Math.min(serverHint.toMillis(), MAX_HINT.toMillis()));
        }
        return Duration.ofMillis(delay);
    }
}
