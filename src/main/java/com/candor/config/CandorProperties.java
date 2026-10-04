package com.candor.config;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Every tunable of the application, bound from the {@code candor.*} keys in
 * application.yml (and from environment variables such as CANDOR_AI_API_KEY).
 * Validated at startup, so a bad value stops the app instead of misbehaving later.
 */
@Validated
@ConfigurationProperties("candor")
public record CandorProperties(
        @Valid @DefaultValue Ai ai,
        @Valid @DefaultValue Queue queue,
        @Valid @DefaultValue RateLimits rateLimits,
        @Valid @DefaultValue Security security) {

    /** The Claude API. Without an API key the board still works; only AI features are off. */
    public record Ai(
            String apiKey,
            @NotBlank @DefaultValue("claude-opus-5-5") String model,
            /* low | medium | high | xhigh | max — how much the model thinks before answering. */
            @NotBlank @DefaultValue("medium") String effort,
            @Min(1024) @DefaultValue("16000") long maxTokens,
            @NotNull @DefaultValue("180s") Duration timeout,
            /* Quick retries inside the SDK; longer back-off retries are the queue's job. */
            @Min(0) @Max(5) @DefaultValue("1") int sdkMaxRetries,
            /* Re-run a request declined by a safety classifier on a fallback model, server-side. */
            @DefaultValue("true") boolean fallbacksEnabled,
            String baseUrl) {

        public boolean configured() {
            return apiKey != null && !apiKey.isBlank();
        }
    }

    /** The PostgreSQL-backed queue that runs AI tasks in the background. */
    public record Queue(
            @DefaultValue("true") boolean workerEnabled,
            /* Tasks processed at the same time by one instance. */
            @Min(1) @Max(64) @DefaultValue("4") int concurrency,
            @NotNull @DefaultValue("2s") Duration pollInterval,
            /* How long a claimed task stays owned by its worker. Must exceed ai.timeout. */
            @NotNull @DefaultValue("5m") Duration lease,
            @Min(1) @Max(10) @DefaultValue("4") int maxAttempts,
            @NotNull @DefaultValue("5s") Duration retryBaseDelay,
            @NotNull @DefaultValue("5m") Duration retryMaxDelay,
            /* Fairness: queued + running tasks one user may have at once. */
            @Min(1) @DefaultValue("3") int maxActivePerUser,
            /* Cost guard: AI tasks one user may start per rolling 24 hours. */
            @Min(1) @DefaultValue("60") int dailyLimitPerUser,
            /* Finished tasks are deleted after this long. */
            @NotNull @DefaultValue("7d") Duration retention) {
    }

    /** Token-bucket rate limits. Each bucket holds {@code capacity} tokens, refilled evenly over {@code period}. */
    public record RateLimits(
            @DefaultValue("true") boolean enabled,
            @Valid @DefaultValue({"300", "1m"}) Policy api,
            @Valid @DefaultValue({"10", "1m"}) Policy auth,
            @Valid @DefaultValue({"10", "1m"}) Policy ai,
            @Valid @DefaultValue({"20", "1h"}) Policy upload) {

        public record Policy(@Min(1) int capacity, @NotNull Duration period) {

            public double refillPerSecond() {
                return capacity / (period.toMillis() / 1000.0);
            }
        }
    }

    public record Security(
            /* Failed logins in a row before the account is locked for lockoutDuration. */
            @Min(1) @DefaultValue("5") int maxFailedLogins,
            @NotNull @DefaultValue("15m") Duration lockoutDuration,
            @Valid @DefaultValue Argon2 argon2) {

        /** Defaults follow the OWASP recommendation for Argon2id: 19 MiB, 2 iterations, 1 lane. */
        public record Argon2(
                @Min(8) @DefaultValue("16") int saltLength,
                @Min(16) @DefaultValue("32") int hashLength,
                @Min(1) @DefaultValue("1") int parallelism,
                @Min(8192) @DefaultValue("19456") int memoryKib,
                @Min(1) @DefaultValue("2") int iterations) {
        }
    }
}
