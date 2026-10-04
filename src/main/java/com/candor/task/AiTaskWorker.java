package com.candor.task;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.candor.config.CandorProperties;
import com.candor.task.AiTaskService.AiTaskEnqueuedEvent;
import com.candor.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Pulls tasks from the queue and runs them, at most {@code concurrency} at a time.
 *
 * <p>One dispatcher thread claims only as many tasks as there are free slots,
 * so a busy instance leaves the rest of the queue to other instances instead
 * of hoarding it. It sleeps between polls, but is woken at once when this
 * instance enqueues a task (after that transaction commits) or when a slot
 * frees up — so a click on "Analyze" starts within milliseconds, while tasks
 * queued by other instances are still picked up within one poll interval.
 *
 * <p>On shutdown it stops claiming and gives running tasks a grace period. A
 * task still running after that keeps its lease until it expires, and then
 * another instance picks it up — nothing is lost.
 */
@Component
public class AiTaskWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(AiTaskWorker.class);
    private static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(30);

    private final AiTaskStore store;
    private final AiTaskProcessor processor;
    private final CandorProperties.Queue settings;
    private final String workerId;
    private final Semaphore slots;
    private final Object signal = new Object();

    private volatile boolean running;
    private boolean wakeRequested;
    private Thread dispatcher;
    private ExecutorService executor;

    public AiTaskWorker(AiTaskStore store, AiTaskProcessor processor, CandorProperties properties) {
        this.store = store;
        this.processor = processor;
        this.settings = properties.queue();
        this.slots = new Semaphore(settings.concurrency());
        this.workerId = ManagementFactory.getRuntimeMXBean().getName() + "/" + UUID.randomUUID().toString().substring(0, 8);
    }

    @Override
    public void start() {
        if (!settings.workerEnabled()) {
            log.info("AI task worker is disabled on this instance (candor.queue.worker-enabled=false)");
            return;
        }
        AtomicInteger threadNumber = new AtomicInteger();
        executor = Executors.newFixedThreadPool(settings.concurrency(),
                r -> Thread.ofPlatform().name("ai-task-" + threadNumber.incrementAndGet()).daemon(false).unstarted(r));
        running = true;
        dispatcher = Thread.ofPlatform().name("ai-task-dispatcher").daemon(true).start(this::dispatchLoop);
        log.info("AI task worker {} started, concurrency {}", workerId, settings.concurrency());
    }

    @Override
    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        wakeUp();
        try {
            dispatcher.join(settings.pollInterval().toMillis() + 1000);
            executor.shutdown();
            if (!executor.awaitTermination(SHUTDOWN_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("Some AI tasks were still running at shutdown; another instance will take them over "
                        + "when their leases expire");
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
        log.info("AI task worker {} stopped", workerId);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onEnqueued(AiTaskEnqueuedEvent event) {
        wakeUp();
    }

    public void wakeUp() {
        synchronized (signal) {
            wakeRequested = true;
            signal.notifyAll();
        }
    }

    private void dispatchLoop() {
        Duration errorBackoff = settings.pollInterval();
        while (running) {
            try {
                int free = slots.availablePermits();
                int claimed = free == 0 ? 0 : dispatch(free);
                errorBackoff = settings.pollInterval();
                // Fully used every free slot and the queue may hold more: go again right away.
                if (claimed == 0 || claimed < free) {
                    await(settings.pollInterval());
                }
            } catch (RuntimeException e) {
                log.error("AI task dispatcher error; retrying in {}s", errorBackoff.toSeconds(), e);
                await(errorBackoff);
                errorBackoff = errorBackoff.multipliedBy(2).compareTo(Duration.ofMinutes(1)) > 0
                        ? Duration.ofMinutes(1) : errorBackoff.multipliedBy(2);
            }
        }
    }

    private int dispatch(int free) {
        List<ClaimedTask> tasks = TenantContext.callAsSystem(() -> store.claim(workerId, free, settings.lease()));
        for (ClaimedTask task : tasks) {
            slots.acquireUninterruptibly();
            executor.execute(() -> {
                try {
                    processor.process(task, workerId);
                } finally {
                    slots.release();
                    wakeUp();
                }
            });
        }
        return tasks.size();
    }

    private void await(Duration timeout) {
        synchronized (signal) {
            if (!wakeRequested && running) {
                try {
                    signal.wait(timeout.toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    running = false;
                }
            }
            wakeRequested = false;
        }
    }

    String workerId() {
        return workerId;
    }
}
