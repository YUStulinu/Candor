package com.candor.ratelimit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Puts an extra, stricter limit on a controller method, on top of the general
 * per-user API limit that every authenticated request already goes through.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimited {

    LimitKind value();

    enum LimitKind {
        /** Login, registration, password changes — per client IP, shared across instances. */
        AUTH,
        /** Starting an AI task — per user, shared across instances (it costs money). */
        AI,
        /** File uploads and imports — per user, in memory. */
        UPLOAD
    }
}
