package com.candor.workspace;

import java.util.List;
import java.util.UUID;

import com.candor.analysis.AnalysisService;
import com.candor.coverletter.CoverLetterService;
import com.candor.job.JobApplication;
import com.candor.job.JobService;
import com.candor.task.AiTaskService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Builds a {@link JobDetail} from the job and its satellites, in one read-only transaction. */
@Component
class JobDetailAssembler {

    private final JobService jobs;
    private final AnalysisService analyses;
    private final CoverLetterService letters;
    private final AiTaskService tasks;

    JobDetailAssembler(JobService jobs, AnalysisService analyses, CoverLetterService letters, AiTaskService tasks) {
        this.jobs = jobs;
        this.analyses = analyses;
        this.letters = letters;
        this.tasks = tasks;
    }

    @Transactional(readOnly = true)
    public JobDetail detail(UUID userId, UUID jobId) {
        JobApplication job = jobs.require(userId, jobId);
        List<JobDetail.HistoryEntry> history = jobs.history(userId, jobId).stream()
                .map(h -> new JobDetail.HistoryEntry(h.getStatus(), h.getChangedAt()))
                .toList();
        return new JobDetail(
                job.getId(), job.getCompany(), job.getRole(), job.getLocation(), job.getWorkMode(), job.getSalary(),
                job.getSeniority(), job.getLink(), job.getContact(), job.getNotes(), job.getDescription(),
                job.getLanguage(), job.getStatus(), job.getSortOrder(), job.getAppliedOn(), job.getFollowUpOn(),
                job.getCvId(), job.getCreatedAt(), job.getUpdatedAt(),
                history,
                analyses.view(userId, job).orElse(null),
                letters.view(userId, jobId).orElse(null),
                tasks.active(userId).stream().filter(t -> jobId.equals(t.jobId())).toList());
    }
}
