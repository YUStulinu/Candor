package com.candor.task;

import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import com.candor.config.CandorProperties;
import com.candor.tenancy.TenantContext;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Queue wiring and housekeeping. The scheduled jobs are idempotent single
 * statements, so running them on every instance at once is harmless.
 */
@Configuration(proxyBeanMethods = false)
public class TaskQueueConfig {

    private static final Logger log = LoggerFactory.getLogger(TaskQueueConfig.class);

    private final AiTaskStore store;
    private final CandorProperties.Queue settings;
    private final AtomicLong queueDepth = new AtomicLong();

    TaskQueueConfig(AiTaskStore store, CandorProperties properties, MeterRegistry meters) {
        this.store = store;
        this.settings = properties.queue();
        Gauge.builder("candor.ai.queue.depth", queueDepth, depth -> depth.get())
                .description("AI tasks waiting to run, across all instances")
                .register(meters);
    }

    @Bean
    RetryBackoff retryBackoff() {
        // java.util.Random is safe to share between the worker threads (ThreadLocalRandom is not).
        return new RetryBackoff(settings.retryBaseDelay(), settings.retryMaxDelay(), new Random());
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT30S")
    void failAbandonedTasks() {
        int failed = TenantContext.callAsSystem(store::failAbandoned);
        if (failed > 0) {
            log.warn("Marked {} abandoned AI tasks as failed", failed);
        }
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT2M")
    void deleteOldTasks() {
        int deleted = TenantContext.callAsSystem(() -> store.deleteFinishedBefore(settings.retention()));
        if (deleted > 0) {
            log.info("Deleted {} finished AI tasks older than {}", deleted, settings.retention());
        }
    }

    @Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT10S")
    void refreshQueueDepth() {
        queueDepth.set(TenantContext.callAsSystem(store::countQueued));
    }
}
