package com.candor.task;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.candor.ai.AiException;
import com.candor.common.ApiException;
import com.candor.tenancy.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs one claimed task to an end state: succeeded, failed, or back in the
 * queue for a later retry. Never throws — whatever happens is recorded on the task.
 */
@Component
public class AiTaskProcessor {

    private static final Logger log = LoggerFactory.getLogger(AiTaskProcessor.class);

    private final Map<AiTaskType, AiTaskHandler> handlers = new EnumMap<>(AiTaskType.class);
    private final AiTaskStore store;
    private final TransactionTemplate transactions;
    private final RetryBackoff backoff;
    private final JsonMapper json;
    private final MeterRegistry meters;

    public AiTaskProcessor(List<AiTaskHandler> handlers, AiTaskStore store, PlatformTransactionManager txManager,
                           RetryBackoff backoff, JsonMapper json, MeterRegistry meters) {
        handlers.forEach(h -> this.handlers.put(h.type(), h));
        this.store = store;
        this.transactions = new TransactionTemplate(txManager);
        this.backoff = backoff;
        this.json = json;
        this.meters = meters;
    }

    public void process(ClaimedTask task, String workerId) {
        Timer.Sample sample = Timer.start(meters);
        MDC.put("taskId", task.id().toString());
        String outcome;
        try {
            outcome = TenantContext.callAs(task.userId(), () -> run(task, workerId));
        } finally {
            MDC.remove("taskId");
        }
        sample.stop(meters.timer("candor.ai.task", "type", task.type().code(), "outcome", outcome));
    }

    private String run(ClaimedTask task, String workerId) {
        AiTaskHandler handler = handlers.get(task.type());
        try {
            if (handler == null) {
                throw new TaskRejectedException("unsupported", "This kind of request is not supported.");
            }
            AiTaskHandler.Prepared prepared = handler.prepare(task);
            String resultJson = json.writeValueAsString(prepared.result());

            // Completion and the result's writes commit together, and only while we still own the task.
            Boolean owned = transactions.execute(status -> {
                if (!store.complete(task.id(), workerId, resultJson, prepared.usage())) {
                    status.setRollbackOnly();
                    return false;
                }
                prepared.apply().run();
                return true;
            });
            if (!Boolean.TRUE.equals(owned)) {
                log.warn("Task {} lost its lease before finishing; its result was discarded", task.id());
                return "lease_lost";
            }
            log.info("Task {} ({}) succeeded on attempt {}", task.id(), task.type().code(), task.attempts());
            return "succeeded";
        } catch (AiException e) {
            return retryOrFail(task, workerId, e.retryable(), e.code(), e.getMessage(), e.retryAfter());
        } catch (TaskRejectedException e) {
            store.fail(task.id(), workerId, e.code(), e.getMessage());
            log.info("Task {} rejected: {}", task.id(), e.code());
            return "rejected";
        } catch (ApiException e) {
            // A business rule no longer holds (the job ad was emptied, the CV deleted...): retrying won't help.
            store.fail(task.id(), workerId, e.code(), e.getMessage());
            log.info("Task {} rejected: {}", task.id(), e.code());
            return "rejected";
        } catch (TransientDataAccessException e) {
            // Includes optimistic/pessimistic locking failures: the user edited the job at the same moment.
            return retryOrFail(task, workerId, true, "temporary_error",
                    "A temporary problem occurred while saving the result. Retrying.", null);
        } catch (RuntimeException e) {
            log.error("Task {} ({}) failed unexpectedly", task.id(), task.type().code(), e);
            store.fail(task.id(), workerId, "internal_error",
                    "Something went wrong while processing this request. Please try again.");
            return "error";
        }
    }

    private String retryOrFail(ClaimedTask task, String workerId, boolean retryable, String code, String message,
                               Duration hint) {
        if (retryable && task.hasAttemptsLeft()) {
            Duration delay = backoff.delayAfter(task.attempts(), hint);
            store.reschedule(task.id(), workerId, delay, code, message);
            log.warn("Task {} attempt {}/{} failed ({}); retrying in {}s", task.id(), task.attempts(),
                    task.maxAttempts(), code, delay.toSeconds());
            return "retry";
        }
        store.fail(task.id(), workerId, code, message);
        log.warn("Task {} failed permanently after attempt {}: {}", task.id(), task.attempts(), code);
        return "failed";
    }
}
