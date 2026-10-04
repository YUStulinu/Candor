package com.candor.task;

import java.util.UUID;

/**
 * A task a worker has claimed and now owns until its lease runs out.
 *
 * @param attempts which attempt this is (1 for the first run)
 * @param payload  the task's input, as stored JSON
 */
public record ClaimedTask(UUID id, UUID userId, UUID jobId, AiTaskType type, String payload,
                          int attempts, int maxAttempts) {

    public boolean hasAttemptsLeft() {
        return attempts < maxAttempts;
    }
}
