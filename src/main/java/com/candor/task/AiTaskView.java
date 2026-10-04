package com.candor.task;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** A task as the API shows it to its owner. {@code result} is set once it succeeded. */
public record AiTaskView(
        UUID id,
        AiTaskType type,
        AiTaskStatus status,
        UUID jobId,
        int attempts,
        int maxAttempts,
        Error error,
        JsonNode result,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        Instant runAfter) {

    public record Error(String code, String message) {
    }
}
