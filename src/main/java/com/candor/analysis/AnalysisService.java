package com.candor.analysis;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.candor.common.Choices;
import com.candor.common.Hashing;
import com.candor.cv.Cv;
import com.candor.cv.CvRepository;
import com.candor.cv.CvService;
import com.candor.job.JobApplication;
import com.candor.job.JobService;
import com.candor.task.AiTaskService;
import com.candor.task.AiTaskType;
import com.candor.task.AiTaskView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AnalysisService {

    static final Set<String> LANGUAGES = Set.of("auto", "en", "ro");

    private final JobService jobs;
    private final CvService cvs;
    private final CvRepository cvRepository;
    private final JobAnalysisRepository analyses;
    private final AiTaskService tasks;

    public AnalysisService(JobService jobs, CvService cvs, CvRepository cvRepository, JobAnalysisRepository analyses,
                           AiTaskService tasks) {
        this.jobs = jobs;
        this.cvs = cvs;
        this.cvRepository = cvRepository;
        this.analyses = analyses;
        this.tasks = tasks;
    }

    /** Checks everything the analysis needs now, so the user hears about a problem at once, not from the queue. */
    @Transactional
    public AiTaskView request(UUID userId, UUID jobId, UUID cvId, String language) {
        JobApplication job = jobs.require(userId, jobId);
        JobService.requireDescription(job);
        Cv cv = cvs.requireForAi(userId, cvId);
        String lang = Choices.oneOf(language, LANGUAGES, "auto");
        return tasks.enqueue(userId, AiTaskType.ANALYZE_MATCH, jobId,
                new AnalyzeMatchHandler.Payload(cv.getId(), lang));
    }

    @Transactional(readOnly = true)
    public Optional<JobAnalysis> find(UUID userId, UUID jobId) {
        return analyses.findByJobIdAndUserId(jobId, userId);
    }

    @Transactional(readOnly = true)
    public Optional<AnalysisView> view(UUID userId, JobApplication job) {
        return find(userId, job.getId()).map(a -> new AnalysisView(a.getResult(), a.getCvId(), a.getCvLabel(),
                a.getLanguage(), a.getCreatedAt(), staleReasons(userId, job, a)));
    }

    /** Why an analysis no longer describes the current job ad and CV, if it doesn't. */
    List<String> staleReasons(UUID userId, JobApplication job, JobAnalysis analysis) {
        List<String> reasons = new ArrayList<>();
        if (!analysis.getJobTextHash().equals(Hashing.sha256Hex(job.getDescription()))) {
            reasons.add("the job ad was edited");
        }
        if (analysis.getCvId() == null) {
            reasons.add("the CV it used was deleted");
        } else {
            cvRepository.findTextHash(analysis.getCvId(), userId)
                    .filter(hash -> !hash.equals(analysis.getCvTextHash()))
                    .ifPresent(hash -> reasons.add("the CV text was changed"));
        }
        return reasons;
    }
}
