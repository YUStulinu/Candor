package com.candor.job;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * One job the user is tracking — a card on the board. The small rules that
 * make the tracker pleasant live here: moving a card into "Applied" stamps the
 * date, and an application waiting on the employer gets a follow-up reminder
 * a week out.
 */
@Entity
@Table(name = "job_applications")
public class JobApplication {

    public static final int FOLLOW_UP_AFTER_DAYS = 7;

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    private String company = "";
    private String role = "";
    private String location = "";
    @Column(name = "work_mode")
    private String workMode = "";
    private String salary = "";
    private String seniority = "";
    private String link = "";
    private String contact = "";
    private String notes = "";
    private String description = "";
    private String language = "";

    @Column(nullable = false)
    private JobStatus status;

    @Column(name = "sort_order", nullable = false)
    private double sortOrder;

    @Column(name = "applied_on")
    private LocalDate appliedOn;

    @Column(name = "follow_up_on")
    private LocalDate followUpOn;

    @Column(name = "cv_id")
    private UUID cvId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected JobApplication() {
    }

    public JobApplication(UUID id, UUID userId, JobStatus status, double sortOrder, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.status = status;
        this.sortOrder = sortOrder;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    /** Applies the non-null text fields of {@code input}. */
    void applyText(JobInput input, Instant now) {
        if (input.company() != null) company = input.company().strip();
        if (input.role() != null) role = input.role().strip();
        if (input.location() != null) location = input.location().strip();
        if (input.workMode() != null) workMode = input.workMode();
        if (input.salary() != null) salary = input.salary().strip();
        if (input.seniority() != null) seniority = input.seniority();
        if (input.link() != null) link = input.link().strip();
        if (input.contact() != null) contact = input.contact().strip();
        if (input.notes() != null) notes = input.notes().strip();
        if (input.description() != null) description = input.description().strip();
        if (input.language() != null) language = input.language();
        updatedAt = now;
    }

    void setDates(LocalDate appliedOn, LocalDate followUpOn) {
        this.appliedOn = appliedOn;
        this.followUpOn = followUpOn;
    }

    void linkCv(UUID cvId) {
        this.cvId = cvId;
    }

    /**
     * Moves the card to a column and position. Returns true when the column
     * changed, which the caller records in the status history.
     */
    boolean moveTo(JobStatus newStatus, double newSortOrder, LocalDate today, Instant now) {
        boolean changed = newStatus != status;
        status = newStatus;
        sortOrder = newSortOrder;
        updatedAt = now;
        if (changed) {
            fillInDates(today);
        }
        return changed;
    }

    /** "Applied" gets today's date; anything awaiting the employer gets a follow-up a week out. */
    void fillInDates(LocalDate today) {
        if (status == JobStatus.APPLIED && appliedOn == null) {
            appliedOn = today;
        }
        if (status.isActive() && followUpOn == null) {
            followUpOn = today.plusDays(FOLLOW_UP_AFTER_DAYS);
        }
    }

    void setSortOrder(double sortOrder) {
        this.sortOrder = sortOrder;
    }

    public boolean hasTitle() {
        return !company.isBlank() || !role.isBlank();
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getCompany() { return company; }
    public String getRole() { return role; }
    public String getLocation() { return location; }
    public String getWorkMode() { return workMode; }
    public String getSalary() { return salary; }
    public String getSeniority() { return seniority; }
    public String getLink() { return link; }
    public String getContact() { return contact; }
    public String getNotes() { return notes; }
    public String getDescription() { return description; }
    public String getLanguage() { return language; }
    public JobStatus getStatus() { return status; }
    public double getSortOrder() { return sortOrder; }
    public LocalDate getAppliedOn() { return appliedOn; }
    public LocalDate getFollowUpOn() { return followUpOn; }
    public UUID getCvId() { return cvId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
