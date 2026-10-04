package com.candor.ratelimit;

import java.time.Duration;
import java.util.Optional;

import com.candor.config.CandorProperties.RateLimits.Policy;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Token buckets stored in PostgreSQL, shared by every instance of the app.
 *
 * <p>Refill and take happen in one statement: INSERT a fresh bucket, or — if it
 * exists — UPDATE it to (refilled tokens − 1), but only WHERE the refilled
 * amount is at least 1. ON CONFLICT DO UPDATE locks the row, so concurrent
 * requests for the same key queue up on it and each sees the previous one's
 * result. No row returned means no token: the request is refused.
 */
public class PostgresRateLimiter implements RateLimiter {

    private static final String TAKE_SQL = """
            INSERT INTO rate_limit_buckets AS b (bucket_key, tokens, updated_at)
            VALUES (:key, :capacity - 1, now())
            ON CONFLICT (bucket_key) DO UPDATE
               SET tokens = LEAST(:capacity, b.tokens + EXTRACT(EPOCH FROM now() - b.updated_at) * :rate) - 1,
                   updated_at = now()
             WHERE LEAST(:capacity, b.tokens + EXTRACT(EPOCH FROM now() - b.updated_at) * :rate) >= 1
            RETURNING tokens
            """;

    private static final String PEEK_SQL = """
            SELECT LEAST(:capacity, tokens + EXTRACT(EPOCH FROM now() - updated_at) * :rate)
              FROM rate_limit_buckets WHERE bucket_key = :key
            """;

    private final JdbcClient jdbc;

    public PostgresRateLimiter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Decision tryConsume(String key, Policy policy) {
        Optional<Double> left = jdbc.sql(TAKE_SQL)
                .param("key", key)
                .param("capacity", (double) policy.capacity())
                .param("rate", policy.refillPerSecond())
                .query(Double.class)
                .optional();
        if (left.isPresent()) {
            return Decision.allow(left.get());
        }
        double tokens = jdbc.sql(PEEK_SQL)
                .param("key", key)
                .param("capacity", (double) policy.capacity())
                .param("rate", policy.refillPerSecond())
                .query(Double.class)
                .optional()
                .orElse(0.0);
        return Decision.deny(tokens, policy);
    }

    /** Buckets untouched for longer than {@code idle} are full again by definition and can go. */
    public int deleteIdle(Duration idle) {
        return jdbc.sql("DELETE FROM rate_limit_buckets WHERE updated_at < now() - make_interval(secs => :secs)")
                .param("secs", (double) idle.toSeconds())
                .update();
    }
}
