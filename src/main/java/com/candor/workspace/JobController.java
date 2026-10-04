package com.candor.workspace;

import java.net.URI;
import java.util.UUID;

import com.candor.ai.CoverLetterOptions;
import com.candor.analysis.AnalysisService;
import com.candor.coverletter.CoverLetterService;
import com.candor.coverletter.CoverLetterView;
import com.candor.job.JobInput;
import com.candor.job.JobService;
import com.candor.job.JobStatus;
import com.candor.ratelimit.RateLimited;
import com.candor.ratelimit.RateLimited.LimitKind;
import com.candor.security.AuthenticatedUser;
import com.candor.task.AiTaskView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Jobs and the AI work on them. Endpoints that start AI work answer
 * 202 Accepted with the queued task; the client polls {@code /api/tasks/{id}}.
 */
@RestController
@RequestMapping("/api/jobs")
class JobController {

    private final JobService jobs;
    private final AnalysisService analyses;
    private final CoverLetterService letters;
    private final JobDetailAssembler details;

    JobController(JobService jobs, AnalysisService analyses, CoverLetterService letters, JobDetailAssembler details) {
        this.jobs = jobs;
        this.analyses = analyses;
        this.letters = letters;
        this.details = details;
    }

    record MoveRequest(@NotNull(message = "Choose a column.") JobStatus status,
                       @Min(0) @Max(10_000) int index) {
    }

    record ExtractRequest(@Size(max = 40_000, message = "The job ad can be at most 40,000 characters.") String text) {
    }

    record AnalyzeRequest(UUID cvId, String language) {
    }

    record GenerateLetterRequest(UUID cvId, @Valid CoverLetterOptions options) {
    }

    record SaveLetterRequest(
            @Size(max = 300, message = "The subject can be at most 300 characters.") String subject,
            @NotBlank(message = "The letter can't be empty.")
            @Size(max = 20_000, message = "The letter can be at most 20,000 characters.") String letter,
            @Valid CoverLetterOptions options) {
    }

    @PostMapping
    ResponseEntity<JobDetail> create(@AuthenticationPrincipal AuthenticatedUser user,
                                     @Valid @RequestBody JobInput body) {
        UUID id = jobs.create(user.id(), body).getId();
        return ResponseEntity.created(URI.create("/api/jobs/" + id)).body(details.detail(user.id(), id));
    }

    @GetMapping("/{id}")
    JobDetail get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return details.detail(user.id(), id);
    }

    @PatchMapping("/{id}")
    JobDetail update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                     @Valid @RequestBody JobInput body) {
        jobs.update(user.id(), id, body);
        return details.detail(user.id(), id);
    }

    /** Drag and drop: put the card at {@code index} (0 = top) in {@code status}'s column. */
    @PutMapping("/{id}/position")
    JobDetail move(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                   @Valid @RequestBody MoveRequest body) {
        jobs.move(user.id(), id, body.status(), body.index());
        return details.detail(user.id(), id);
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        jobs.delete(user.id(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/extract-details")
    @RateLimited(LimitKind.AI)
    ResponseEntity<AiTaskView> extractDetails(@AuthenticationPrincipal AuthenticatedUser user,
                                              @Valid @RequestBody ExtractRequest body) {
        return accepted(jobs.requestDetailsExtraction(user.id(), body.text()));
    }

    @PostMapping("/{id}/analysis")
    @RateLimited(LimitKind.AI)
    ResponseEntity<AiTaskView> analyze(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                       @RequestBody AnalyzeRequest body) {
        return accepted(analyses.request(user.id(), id, body.cvId(), body.language()));
    }

    @PostMapping("/{id}/cover-letter/generate")
    @RateLimited(LimitKind.AI)
    ResponseEntity<AiTaskView> generateLetter(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                              @Valid @RequestBody GenerateLetterRequest body) {
        return accepted(letters.request(user.id(), id, body.cvId(), body.options()));
    }

    @PutMapping("/{id}/cover-letter")
    CoverLetterView saveLetter(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                               @Valid @RequestBody SaveLetterRequest body) {
        return letters.saveEdits(user.id(), id, body.subject(), body.letter(), body.options());
    }

    private static ResponseEntity<AiTaskView> accepted(AiTaskView task) {
        return ResponseEntity.accepted().location(URI.create("/api/tasks/" + task.id())).body(task);
    }
}
