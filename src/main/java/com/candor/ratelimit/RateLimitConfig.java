package com.candor.ratelimit;

import java.time.Duration;

import com.candor.config.CandorProperties;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class RateLimitConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(RateLimitConfig.class);

    private final CandorProperties properties;
    private final InMemoryRateLimiter local = new InMemoryRateLimiter();
    private final PostgresRateLimiter shared;
    private final MeterRegistry meters;

    RateLimitConfig(CandorProperties properties, JdbcClient jdbc, MeterRegistry meters) {
        this.properties = properties;
        this.shared = new PostgresRateLimiter(jdbc);
        this.meters = meters;
    }

    @Bean
    PostgresRateLimiter postgresRateLimiter() {
        return shared;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RateLimitInterceptor(properties.rateLimits(), local, shared, meters))
                .addPathPatterns("/api/**");
    }

    /** Housekeeping: forget buckets that are full again, in memory and in the database. */
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    void evictIdleBuckets() {
        CandorProperties.RateLimits limits = properties.rateLimits();
        local.evictIdle(limits.api().period().compareTo(limits.upload().period()) > 0 ? limits.api() : limits.upload());
        Duration longest = limits.auth().period().compareTo(limits.ai().period()) > 0
                ? limits.auth().period() : limits.ai().period();
        int deleted = shared.deleteIdle(longest.plusMinutes(1));
        if (deleted > 0) {
            log.debug("Deleted {} idle rate-limit buckets", deleted);
        }
    }
}
