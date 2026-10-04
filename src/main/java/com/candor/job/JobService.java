package com.candor.job;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.OptionalDouble;
import java.util.UUID;

import com.candor.common.ApiException;
import com.candor.common.Ids;
import com.candor.cv.CvService;
import com.candor.task.AiTaskService;
import com.candor.task.AiTaskType;
import com.candor.task.AiTaskView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class JobService {

    static final int MAX_JOBS_PER_USER = 2_000;
    public static final int MIN_DESCRIPTION_FOR_AI = 80;

    private final JobRepository jobs;
    private final StatusChangeRepository history;
    private final CvService cvs;
    private final AiTaskService tasks;
    private final Clock clock;

    public JobService(JobRepository jobs, StatusChangeRepository history, CvService cvs, AiTaskService tasks,
                      Clock clock) {
        this.jobs = jobs;
        this.history = history;
        this.cvs = cvs;
        this.tasks = tasks;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public JobApplication require(UUID userId, UUID jobId) {
        return jobs.findByIdAndUserId(jobId, userId).orElseThrow(() -> ApiException.notFound("Job"));
    }

    @Transactional(readOnly = true)
    public List<StatusChange> history(UUID userId, UUID jobId) {
        return history.findByJobIdAndUserIdOrderByChangedAtAscIdAsc(jobId, userId);
    }

    /** New cards go on top of their column. */
    @Transactional
    public JobApplication create(UUID userId, JobInput input) {
        if (jobs.countByUserId(userId) >= MAX_JOBS_PER_USER) {
            throw ApiException.conflict("job_limit", "You can track up to " + MAX_JOBS_PER_USER + " jobs.");
        }
        JobStatus status = input.status() == null ? JobStatus.SAVED : input.status();
        double top = jobs.findTopSortOrder(userId, status).map(min -> min - BoardOrdering.GAP).orElse(0.0);
        Instant now = clock.instant();

        JobApplication job = new JobApplication(Ids.newId(), userId, status, top, now);
        job.applyText(input, now);
        if (!job.hasTitle()) {
            throw ApiException.badRequest("missing_title", "Add at least a company or a role.");
        }
        job.setDates(parseDate(input.appliedOn(), null), parseDate(input.followUpOn(), null));
        job.fillInDates(today());
        if (input.cvId() != null) {
            job.linkCv(requireOwnCv(userId, input.cvId()));
        }
        jobs.save(job);
        history.save(new StatusChange(job.getId(), userId, status, now));
        return job;
    }

    @Transactional
    public JobApplication update(UUID userId, UUID jobId, JobInput input) {
        JobApplication job = require(userId, jobId);
        job.applyText(input, clock.instant());
        if (!job.hasTitle()) {
            throw ApiException.badRequest("missing_title", "A job needs at least a company or a role.");
        }
        job.setDates(parseDate(input.appliedOn(), job.getAppliedOn()), parseDate(input.followUpOn(), job.getFollowUpOn()));
        if (input.cvId() != null) {
            job.linkCv(requireOwnCv(userId, input.cvId()));
        }
        if (input.status() != null && input.status() != job.getStatus()) {
            moveInternal(userId, job, input.status(), 0);
        }
        return job;
    }

    /**
     * Moves a card to {@code index} within {@code status}'s column (0 = top).
     * The server computes the position, so two clients can't corrupt the order.
     */
    @Transactional
    public JobApplication move(UUID userId, UUID jobId, JobStatus status, int index) {
        JobApplication job = require(userId, jobId);
        moveInternal(userId, job, status, index);
        return job;
    }

    private void moveInternal(UUID userId, JobApplication job, JobStatus status, int index) {
        List<JobApplication> column = jobs.findByUserIdAndStatusOrderBySortOrder(userId, status).stream()
                .filter(other -> !other.getId().equals(job.getId()))
                .toList();
        double[] positions = column.stream().mapToDouble(other -> other.getSortOrder()).toArray();

        OptionalDouble position = BoardOrdering.positionAt(positions, index);
        if (position.isEmpty()) {
            positions = BoardOrdering.evenlySpaced(column.size());
            for (int i = 0; i < column.size(); i++) {
                column.get(i).setSortOrder(positions[i]);
            }
            position = BoardOrdering.positionAt(positions, index);
        }

        Instant now = clock.instant();
        if (job.moveTo(status, position.orElseThrow(), today(), now)) {
            history.save(new StatusChange(job.getId(), userId, status, now));
        }
    }

    /** Re-creates a job from a backup, under a new id. Returns null for an entry with neither company nor role. */
    @Transactional
    public UUID restore(UUID userId, RestoredJob restored) {
        JobApplication job = new JobApplication(Ids.newId(), userId, restored.status(), restored.order(),
                restored.createdAt());
        job.applyText(restored.fields(), restored.createdAt());
        if (!job.hasTitle()) {
            return null;
        }
        job.setDates(restored.appliedOn(), restored.followUpOn());
        job.linkCv(restored.cvId());
        jobs.save(job);
        List<RestoredJob.Move> moves = restored.history().isEmpty()
                ? List.of(new RestoredJob.Move(restored.status(), restored.createdAt()))
                : restored.history();
        moves.forEach(m -> history.save(new StatusChange(job.getId(), userId, m.status(), m.at())));
        return job.getId();
    }

    @Transactional(readOnly = true)
    public long count(UUID userId) {
        return jobs.countByUserId(userId);
    }

    @Transactional
    public void delete(UUID userId, UUID jobId) {
        jobs.delete(require(userId, jobId));
    }

    /** Records which CV the job was last worked on with (see {@link JobRepository#linkCv}). */
    @Transactional
    public void linkCv(UUID userId, UUID jobId, UUID cvId) {
        jobs.linkCv(jobId, userId, cvId);
    }

    /** Queues "read the details from this job ad". Nothing is saved until the user adds the job. */
    public AiTaskView requestDetailsExtraction(UUID userId, String jobAdText) {
        String text = jobAdText == null ? "" : jobAdText.strip();
        if (text.length() < MIN_DESCRIPTION_FOR_AI) {
            throw ApiException.badRequest("ad_too_short",
                    "Paste the full job ad first — there is not enough text to read details from.");
        }
        return tasks.enqueue(userId, AiTaskType.EXTRACT_JOB, null, new ExtractJobHandler.Payload(text));
    }

    public static void requireDescription(JobApplication job) {
        if (job.getDescription().strip().length() < MIN_DESCRIPTION_FOR_AI) {
            throw ApiException.badRequest("missing_description",
                    "Paste the full job ad into the Details tab first — this needs the job description.");
        }
    }

    private UUID requireOwnCv(UUID userId, UUID cvId) {
        return cvs.findOptional(userId, cvId).orElseThrow(() -> ApiException.notFound("CV")).getId();
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    /** null keeps the current value, "" clears it, "YYYY-MM-DD" sets it. */
    private static LocalDate parseDate(String value, LocalDate current) {
        if (value == null) {
            return current;
        }
        if (value.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("invalid_date", "\"" + value + "\" is not a valid date.");
        }
    }
}
