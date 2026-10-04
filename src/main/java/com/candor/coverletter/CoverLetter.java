package com.candor.coverletter;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.candor.ai.CoverLetterOptions;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The latest cover letter for one job — generated, then possibly edited by the user. */
@Entity
@Table(name = "cover_letters")
public class CoverLetter {

    @Id
    @Column(name = "job_id")
    private UUID jobId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "cv_id")
    private UUID cvId;

    @Column(nullable = false, length = 300)
    private String subject = "";

    @Column(nullable = false)
    private String body;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private CoverLetterOptions options;

    /** Figures in the letter that appear neither in the CV nor in the user's notes. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "unchecked_numbers", nullable = false)
    private List<String> uncheckedNumbers = List.of();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected CoverLetter() {
    }

    public CoverLetter(UUID jobId, UUID userId, Instant now) {
        this.jobId = jobId;
        this.userId = userId;
        this.createdAt = now;
    }

    public void replace(String subject, String body, CoverLetterOptions options, UUID cvId,
                        List<String> uncheckedNumbers, Instant now) {
        this.subject = subject;
        this.body = body;
        this.options = options;
        this.cvId = cvId;
        this.uncheckedNumbers = List.copyOf(uncheckedNumbers);
        this.updatedAt = now;
    }

    public UUID getJobId() { return jobId; }
    public UUID getUserId() { return userId; }
    public UUID getCvId() { return cvId; }
    public String getSubject() { return subject; }
    public String getBody() { return body; }
    public CoverLetterOptions getOptions() { return options; }
    public List<String> getUncheckedNumbers() { return uncheckedNumbers; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
