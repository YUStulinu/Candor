package com.candor.cv;

import java.time.Instant;
import java.util.UUID;

import com.candor.common.Hashing;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One version of a user's CV: the text read from the uploaded file, and its ATS checks. */
@Entity
@Table(name = "cvs")
public class Cv {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, length = 80)
    private String label;

    @Column(nullable = false)
    private String filename;

    @Column(nullable = false)
    private String text;

    @Column(name = "text_hash", nullable = false, length = 64)
    private String textHash;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private CvHealth health;

    @Column(name = "is_default", nullable = false)
    private boolean isDefault;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected Cv() {
    }

    public Cv(UUID id, UUID userId, String label, String filename, String text, boolean isDefault, Instant now) {
        this.id = id;
        this.userId = userId;
        this.label = label;
        this.filename = filename;
        this.isDefault = isDefault;
        this.createdAt = now;
        replaceText(text, now);
    }

    /** New text (e.g. the user fixed what the parser got wrong): the checks and fingerprint follow it. */
    public void replaceText(String newText, Instant now) {
        this.text = newText;
        this.textHash = Hashing.sha256Hex(newText);
        this.health = CvHealthChecker.check(newText);
        this.updatedAt = now;
    }

    public void rename(String newLabel, Instant now) {
        this.label = newLabel;
        this.updatedAt = now;
    }

    void setDefault(boolean value, Instant now) {
        this.isDefault = value;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getLabel() {
        return label;
    }

    public String getFilename() {
        return filename;
    }

    public String getText() {
        return text;
    }

    public String getTextHash() {
        return textHash;
    }

    public CvHealth getHealth() {
        return health;
    }

    public boolean isDefault() {
        return isDefault;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
