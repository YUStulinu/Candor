package com.candor.ai;

import java.time.Duration;

/**
 * A failed AI call, classified for the task queue: retryable failures (rate
 * limits, overload, network) are tried again later with back-off; permanent
 * ones (a rejected key, a refusal, a cut-off answer) fail the task at once,
 * so the queue never pays for the same doomed request over and over.
 */
public class AiException extends RuntimeException {

    private final String code;
    private final boolean retryable;
    private final Duration retryAfter;

    public AiException(String code, String userMessage, boolean retryable, Duration retryAfter, Throwable cause) {
        super(userMessage, cause);
        this.code = code;
        this.retryable = retryable;
        this.retryAfter = retryAfter;
    }

    public static AiException retryable(String code, String userMessage, Duration retryAfter, Throwable cause) {
        return new AiException(code, userMessage, true, retryAfter, cause);
    }

    public static AiException permanent(String code, String userMessage, Throwable cause) {
        return new AiException(code, userMessage, false, null, cause);
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }

    /** The server's own hint (Retry-After header), if it gave one. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
