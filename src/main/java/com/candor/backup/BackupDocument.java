package com.candor.backup;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.candor.ai.CoverLetterOptions;
import com.candor.cv.CvHealth;
import com.candor.job.JobStatus;
import com.candor.matching.MatchResult;

/** The export format (version 2). Ids are strings, kept only to link records inside the file: on import every record gets a new id. */
public record BackupDocument(String app, int version, Instant exportedAt, List<CvEntry> cvs, List<JobEntry> jobs) {

    public static final String APP = "candor";
    public static final int VERSION = 2;

    public record CvEntry(String id, String label, String filename, String text, CvHealth health, boolean isDefault,
                          Instant createdAt) {
    }

    public record JobEntry(
            String id, String company, String role, String location, String workMode, String salary, String seniority,
            String link, String contact, String notes, String description, String language, JobStatus status,
            double order, LocalDate appliedOn, LocalDate followUpOn, String cvId, Instant createdAt,
            List<HistoryEntry> history, AnalysisEntry analysis, LetterEntry coverLetter) {
    }

    public record HistoryEntry(JobStatus status, Instant at) {
    }

    public record AnalysisEntry(MatchResult result, String cvId, String cvLabel, String language,
                                String cvTextHash, String jobTextHash, Instant createdAt) {
    }

    public record LetterEntry(String subject, String letter, CoverLetterOptions options, String cvId,
                              List<String> uncheckedNumbers, Instant updatedAt) {
    }
}
