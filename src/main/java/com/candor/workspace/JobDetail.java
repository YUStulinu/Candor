package com.candor.workspace;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.candor.analysis.AnalysisView;
import com.candor.coverletter.CoverLetterView;
import com.candor.job.JobStatus;
import com.candor.task.AiTaskView;

/** Everything the job panel shows: details, history, analysis, letter, and AI work in progress. */
public record JobDetail(
        UUID id,
        String company,
        String role,
        String location,
        String workMode,
        String salary,
        String seniority,
        String link,
        String contact,
        String notes,
        String description,
        String language,
        JobStatus status,
        double order,
        LocalDate appliedOn,
        LocalDate followUpOn,
        UUID cvId,
        Instant createdAt,
        Instant updatedAt,
        List<HistoryEntry> history,
        AnalysisView analysis,
        CoverLetterView coverLetter,
        List<AiTaskView> activeTasks) {

    public record HistoryEntry(JobStatus status, Instant at) {
    }
}
