package com.candor.analysis;

import java.time.Instant;
import java.util.UUID;

import com.candor.matching.MatchResult;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * The latest analysis of one job. Score and band are copied out of the JSON
 * result into their own columns so the board can show them without reading
 * (or parsing) the whole document.
 */
@Entity
@Table(name = "job_analyses")
public class JobAnalysis {

    @Id
    @Column(name = "job_id")
    private UUID jobId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "cv_id")
    private UUID cvId;

    @Column(name = "cv_label", nullable = false)
    private String cvLabel;

    @Column(nullable = false)
    private String language;

    @Column(nullable = false)
    private int score;

    @Column(nullable = false)
    private String band;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private MatchResult result;

    @Column(name = "cv_text_hash", nullable = false, length = 64)
    private String cvTextHash;

    @Column(name = "job_text_hash", nullable = false, length = 64)
    private String jobTextHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected JobAnalysis() {
    }

    public JobAnalysis(UUID jobId, UUID userId) {
        this.jobId = jobId;
        this.userId = userId;
    }

    public void replace(MatchResult result, UUID cvId, String cvLabel, String language, String cvTextHash,
                        String jobTextHash, Instant now) {
        this.result = result;
        this.score = result.score();
        this.band = result.band().code();
        this.cvId = cvId;
        this.cvLabel = cvLabel;
        this.language = language;
        this.cvTextHash = cvTextHash;
        this.jobTextHash = jobTextHash;
        this.createdAt = now;
    }

    public UUID getJobId() { return jobId; }
    public UUID getUserId() { return userId; }
    public UUID getCvId() { return cvId; }
    public String getCvLabel() { return cvLabel; }
    public String getLanguage() { return language; }
    public int getScore() { return score; }
    public String getBand() { return band; }
    public MatchResult getResult() { return result; }
    public String getCvTextHash() { return cvTextHash; }
    public String getJobTextHash() { return jobTextHash; }
    public Instant getCreatedAt() { return createdAt; }
}
