package com.candor.ratelimit;

import java.util.Optional;
import java.util.UUID;

import com.candor.common.ApiException;
import com.candor.config.CandorProperties;
import com.candor.config.CandorProperties.RateLimits.Policy;
import com.candor.ratelimit.RateLimited.LimitKind;
import com.candor.tenancy.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Applies the rate limits before a controller method runs:
 * <ul>
 *   <li>every authenticated API call: the general per-user limit (in memory);</li>
 *   <li>methods marked {@link RateLimited}: their stricter limit on top.</li>
 * </ul>
 * A refused request becomes a 429 problem response with a Retry-After header.
 */
public class RateLimitInterceptor implements HandlerInterceptor {

    private final CandorProperties.RateLimits limits;
    private final RateLimiter local;
    private final RateLimiter shared;
    private final MeterRegistry meters;

    public RateLimitInterceptor(CandorProperties.RateLimits limits, RateLimiter local, RateLimiter shared,
                                MeterRegistry meters) {
        this.limits = limits;
        this.local = local;
        this.shared = shared;
        this.meters = meters;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!limits.enabled() || !(handler instanceof HandlerMethod method)) {
            return true;
        }
        Optional<UUID> userId = TenantContext.currentUserId();
        userId.ifPresent(id -> enforce("api", local, "api:user:" + id, limits.api(), response));

        RateLimited annotation = method.getMethodAnnotation(RateLimited.class);
        if (annotation != null) {
            LimitKind kind = annotation.value();
            String subject = kind == LimitKind.AUTH || userId.isEmpty()
                    ? "ip:" + request.getRemoteAddr()
                    : "user:" + userId.get();
            switch (kind) {
                case AUTH -> enforce("auth", shared, "auth:" + subject, limits.auth(), response);
                case AI -> enforce("ai", shared, "ai:" + subject, limits.ai(), response);
                case UPLOAD -> enforce("upload", local, "upload:" + subject, limits.upload(), response);
            }
        }
        return true;
    }

    private void enforce(String name, RateLimiter limiter, String key, Policy policy, HttpServletResponse response) {
        RateLimiter.Decision decision = limiter.tryConsume(key, policy);
        response.setHeader("RateLimit-Limit", String.valueOf(policy.capacity()));
        response.setHeader("RateLimit-Remaining", String.valueOf(decision.remaining()));
        if (!decision.allowed()) {
            meters.counter("candor.ratelimit.rejected", "limit", name).increment();
            throw ApiException.tooManyRequests("rate_limited",
                    "Too many requests. Wait " + Math.max(1, decision.retryAfter().toSeconds())
                            + " seconds and try again.",
                    decision.retryAfter());
        }
    }
}
