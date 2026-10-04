package com.candor.job;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** A job coming back from a backup file, already sanitized, with its CV reference remapped. */
public record RestoredJob(JobInput fields, JobStatus status, double order, LocalDate appliedOn, LocalDate followUpOn,
                          UUID cvId, Instant createdAt, List<Move> history) {

    public record Move(JobStatus status, Instant at) {
    }
}
