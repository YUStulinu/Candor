package com.candor.task;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.candor.ai.AiGateway.AiUsage;
import com.candor.common.Ids;
import com.candor.config.CandorProperties.RateLimits.Policy;
import com.candor.ratelimit.PostgresRateLimiter;
import com.candor.support.IntegrationTest;
import com.candor.tenancy.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** The queue's SQL under concurrency. The background worker is paused, so the test drives the queue itself. */
class AiTaskStoreIT extends IntegrationTest {

    @Autowired
    AiTaskWorker worker;

    @BeforeEach
    void pauseWorker() {
        worker.stop();
    }

    @AfterEach
    void resumeWorker() {
        worker.start();
    }

    @Autowired
    AiTaskStore store;

    @Autowired
    PostgresRateLimiter rateLimiter;

    private UUID newUserId() {
        return UUID.fromString(newUser().get("/api/auth/me").text("id"));
    }

    private void insertTasks(UUID userId, int count) {
        TenantContext.runAs(userId, () -> {
            for (int i = 0; i < count; i++) {
                store.insert(Ids.newId(), userId, null, AiTaskType.EXTRACT_JOB, "{\"text\":\"ad\"}", 3);
            }
        });
    }

    @Test
    void concurrentWorkersNeverClaimTheSameTask() throws Exception {
        UUID userId = newUserId();
        insertTasks(userId, 60);
        Set<UUID> claimed = ConcurrentHashMap.newKeySet();
        AtomicInteger duplicates = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService workers = Executors.newFixedThreadPool(8)) {
            for (int w = 0; w < 8; w++) {
                String workerId = "worker-" + w;
                workers.execute(() -> {
                    awaitQuietly(start);
                    List<ClaimedTask> batch;
                    do {
                        batch = TenantContext.callAsSystem(() -> store.claim(workerId, 3, Duration.ofMinutes(5)));
                        batch.stream().filter(t -> t.userId().equals(userId))
                                .forEach(t -> { if (!claimed.add(t.id())) duplicates.incrementAndGet(); });
                    } while (!batch.isEmpty());
                });
            }
            start.countDown();
        }

        assertThat(duplicates).hasValue(0);
        assertThat(claimed).hasSize(60);
    }

    @Test
    void anExpiredLeaseIsTakenOverAndTheOldWorkerIsFencedOut() throws InterruptedException {
        UUID userId = newUserId();
        insertTasks(userId, 1);
        ClaimedTask first = claimOwn("crashed-worker", userId, Duration.ofSeconds(1));
        assertThat(first.attempts()).isEqualTo(1);

        assertThat(claimOwn("other-worker", userId, Duration.ofMinutes(5))).as("lease still valid").isNull();
        Thread.sleep(1500);
        ClaimedTask second = claimOwn("other-worker", userId, Duration.ofMinutes(5));

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.attempts()).isEqualTo(2);
        boolean lateCompletion = TenantContext.callAs(userId, () ->
                store.complete(first.id(), "crashed-worker", "{}", new AiUsage("m", 1, 1)));
        boolean ownerCompletion = TenantContext.callAs(userId, () ->
                store.complete(first.id(), "other-worker", "{\"ok\":true}", new AiUsage("m", 1, 1)));
        assertThat(lateCompletion).as("the worker that lost its lease can't complete the task").isFalse();
        assertThat(ownerCompletion).isTrue();
        assertThat(TenantContext.callAs(userId, () -> store.find(userId, first.id())).orElseThrow().status())
                .isEqualTo(AiTaskStatus.SUCCEEDED);
    }

    @Test
    void aTaskWhoseWorkerDiedOnItsLastAttemptIsMarkedFailed() throws InterruptedException {
        UUID userId = newUserId();
        TenantContext.runAs(userId, () ->
                store.insert(Ids.newId(), userId, null, AiTaskType.EXTRACT_JOB, "{}", 1));
        ClaimedTask task = claimOwn("dying-worker", userId, Duration.ofSeconds(1));
        Thread.sleep(1500);

        TenantContext.callAsSystem(store::failAbandoned);

        AiTaskView view = TenantContext.callAs(userId, () -> store.find(userId, task.id())).orElseThrow();
        assertThat(view.status()).isEqualTo(AiTaskStatus.FAILED);
        assertThat(view.error().code()).isEqualTo("abandoned");
    }

    @Test
    void theSharedRateLimiterHoldsUnderConcurrency() throws Exception {
        Policy fivePerHour = new Policy(5, Duration.ofHours(1));
        String key = "test:" + UUID.randomUUID();
        AtomicInteger allowed = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService clients = Executors.newFixedThreadPool(10)) {
            for (int i = 0; i < 40; i++) {
                clients.execute(() -> {
                    awaitQuietly(start);
                    if (rateLimiter.tryConsume(key, fivePerHour).allowed()) {
                        allowed.incrementAndGet();
                    }
                });
            }
            start.countDown();
        }

        assertThat(allowed).hasValue(5);
        assertThat(rateLimiter.tryConsume(key, fivePerHour).retryAfter()).isGreaterThan(Duration.ofMinutes(10));
    }

    /** Claims until it gets one of this user's tasks (other tests' leftovers may also be queued). */
    private ClaimedTask claimOwn(String workerId, UUID userId, Duration lease) {
        List<ClaimedTask> others = new ArrayList<>();
        try {
            while (true) {
                List<ClaimedTask> batch = TenantContext.callAsSystem(() -> store.claim(workerId, 1, lease));
                if (batch.isEmpty()) {
                    return null;
                }
                if (batch.getFirst().userId().equals(userId)) {
                    return batch.getFirst();
                }
                others.addAll(batch);
            }
        } finally {
            others.forEach(t -> TenantContext.callAsSystem(() -> store.fail(t.id(), workerId, "test", "cleared by test")));
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
