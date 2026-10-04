package com.candor.workspace;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.candor.job.JobStatus;

/**
 * A card on the board: what the board shows, and nothing heavier. No job ad,
 * no notes, no analysis document — just the score and band from their own columns.
 */
public record JobSummary(
        UUID id,
        String company,
        String role,
        String location,
        String workMode,
        String salary,
        JobStatus status,
        double order,
        LocalDate appliedOn,
        LocalDate followUpOn,
        Instant createdAt,
        Match analysis) {

    public record Match(int score, String band, String cvLabel) {
    }

    /** Used by the JPQL constructor expression in {@link BoardQueries}; the analysis columns are null without one. */
    public JobSummary(UUID id, String company, String role, String location, String workMode, String salary,
                      JobStatus status, double order, LocalDate appliedOn, LocalDate followUpOn, Instant createdAt,
                      Integer score, String band, String cvLabel) {
        this(id, company, role, location, workMode, salary, status, order, appliedOn, followUpOn, createdAt,
                score == null ? null : new Match(score, band, cvLabel));
    }
}
