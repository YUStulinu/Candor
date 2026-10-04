package com.candor.task;

import com.candor.ai.AiGateway.AiUsage;

/**
 * Does the work of one task type. Each feature (job ads, analysis, letters)
 * provides its own handler; the worker finds them by {@link #type()}.
 *
 * <p>Work is split in two on purpose:
 * <ol>
 *   <li>{@link #prepare} reads what it needs and calls the AI — slow, and
 *       outside any database transaction, so no connection is held while waiting;</li>
 *   <li>{@link Prepared#apply} writes the outcome. The processor runs it in the
 *       same transaction that marks the task succeeded, and only if this worker
 *       still owns the task. A worker whose lease expired mid-call can never
 *       overwrite the result of the worker that took over.</li>
 * </ol>
 * Both run with the task owner's tenant scope, so row-level security applies.
 */
public interface AiTaskHandler {

    AiTaskType type();

    Prepared prepare(ClaimedTask task);

    /**
     * @param result what the API returns as the task's result (serialized to JSON)
     * @param apply  database writes to commit together with the task's completion
     */
    record Prepared(Object result, AiUsage usage, Runnable apply) {
    }
}
