package com.candor.task;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.candor.ai.AiGateway;
import com.candor.common.ApiException;
import com.candor.common.Ids;
import com.candor.config.CandorProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The request side of the queue: starting tasks (with quotas), looking them up, cancelling them.
 */
@Service
public class AiTaskService {

    private final AiTaskStore store;
    private final AiGateway ai;
    private final CandorProperties.Queue settings;
    private final JsonMapper json;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public AiTaskService(AiTaskStore store, AiGateway ai, CandorProperties properties, JsonMapper json,
                         ApplicationEventPublisher events, Clock clock) {
        this.store = store;
        this.ai = ai;
        this.settings = properties.queue();
        this.json = json;
        this.events = events;
        this.clock = clock;
    }

    public boolean aiEnabled() {
        return ai.isConfigured();
    }

    /**
     * Queues an AI task and returns at once; a worker picks it up within moments.
     *
     * <p>Idempotent per job: asking again while the same kind of task for the
     * same job is still queued or running returns that task instead of paying
     * for a second one. Quotas are checked under a per-user advisory lock.
     */
    @Transactional
    public AiTaskView enqueue(UUID userId, AiTaskType type, UUID jobId, Object payload) {
        if (!ai.isConfigured()) {
            throw ApiException.unavailable("ai_disabled",
                    "AI features are not configured on this server. Ask the administrator to set an API key.");
        }
        store.lockUserQueue(userId);

        if (jobId != null) {
            Optional<AiTaskView> running = store.findActive(userId, jobId, type);
            if (running.isPresent()) {
                return running.get();
            }
        }

        int active = store.countActive(userId);
        if (active >= settings.maxActivePerUser()) {
            throw ApiException.tooManyRequests("too_many_active_tasks",
                    "You already have " + active + " AI requests in progress. Wait for one to finish, then try again.",
                    Duration.ofSeconds(15));
        }
        AiTaskStore.DailyCount today = store.countLastDay(userId);
        if (today.count() >= settings.dailyLimitPerUser()) {
            Duration wait = today.oldestExpiresAt() == null
                    ? Duration.ofHours(1)
                    : Duration.between(clock.instant(), today.oldestExpiresAt());
            throw ApiException.tooManyRequests("daily_ai_limit",
                    "You've reached today's limit of " + settings.dailyLimitPerUser()
                            + " AI requests. It frees up gradually over the next 24 hours.",
                    wait.isNegative() ? Duration.ofMinutes(1) : wait);
        }

        UUID id = Ids.newId();
        store.insert(id, userId, jobId, type, json.writeValueAsString(payload), settings.maxAttempts())
                .orElseThrow(() -> ApiException.conflict("task_conflict", "That request is already in progress."));
        events.publishEvent(new AiTaskEnqueuedEvent(id));
        return store.find(userId, id).orElseThrow();
    }

    public AiTaskView get(UUID userId, UUID taskId) {
        return store.find(userId, taskId).orElseThrow(() -> ApiException.notFound("Task"));
    }

    public List<AiTaskView> active(UUID userId) {
        return store.findActive(userId);
    }

    public AiTaskView cancel(UUID userId, UUID taskId) {
        AiTaskView task = get(userId, taskId);
        if (task.status() != AiTaskStatus.QUEUED || !store.cancel(userId, taskId)) {
            throw ApiException.conflict("not_cancellable",
                    "Only a request still waiting in the queue can be cancelled.");
        }
        return get(userId, taskId);
    }

    public UsageView usage(UUID userId) {
        AiTaskStore.Usage usage = store.usage(userId);
        return new UsageView(usage.tasksLastDay(), settings.dailyLimitPerUser(), settings.maxActivePerUser(),
                usage.inputTokensLast30Days(), usage.outputTokensLast30Days());
    }

    public record UsageView(int requestsLast24h, int dailyLimit, int maxConcurrent,
                            long inputTokensLast30Days, long outputTokensLast30Days) {
    }

    /** Published inside the enqueueing transaction; the worker reacts only after it commits. */
    public record AiTaskEnqueuedEvent(UUID taskId) {
    }
}
