package com.candor.analysis;

import java.time.Clock;
import java.util.UUID;

import com.candor.ai.AiGateway;
import com.candor.ai.AiGateway.AiResponse;
import com.candor.ai.AiGateway.MatchRequest;
import com.candor.common.Hashing;
import com.candor.cv.Cv;
import com.candor.cv.CvService;
import com.candor.job.JobApplication;
import com.candor.job.JobService;
import com.candor.matching.MatchDraft;
import com.candor.matching.MatchResult;
import com.candor.matching.MatchScorer;
import com.candor.task.AiTaskHandler;
import com.candor.task.AiTaskType;
import com.candor.task.ClaimedTask;
import com.candor.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * CV + job ad → Claude's claims → verified and scored by {@link MatchScorer} →
 * saved as the job's analysis. Inputs are read when the task runs, not when it
 * was queued, so an edit made while it waited is included.
 */
@Component
class AnalyzeMatchHandler implements AiTaskHandler {

    record Payload(UUID cvId, String language) {
    }

    record Outcome(int score, MatchResult.Band band) {
    }

    private final AiGateway ai;
    private final JobService jobs;
    private final CvService cvs;
    private final JobAnalysisRepository analyses;
    private final JsonMapper json;
    private final Clock clock;

    AnalyzeMatchHandler(AiGateway ai, JobService jobs, CvService cvs, JobAnalysisRepository analyses,
                        JsonMapper json, Clock clock) {
        this.ai = ai;
        this.jobs = jobs;
        this.cvs = cvs;
        this.analyses = analyses;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public AiTaskType type() {
        return AiTaskType.ANALYZE_MATCH;
    }

    @Override
    public Prepared prepare(ClaimedTask task) {
        Payload payload = json.readValue(task.payload(), Payload.class);
        JobApplication job = jobs.require(task.userId(), task.jobId());
        JobService.requireDescription(job);
        Cv cv = cvs.findOptional(task.userId(), payload.cvId()).orElseThrow(() ->
                new TaskRejectedException("cv_deleted", "The CV chosen for this analysis was deleted. Pick another one."));

        AiResponse<MatchDraft> response = ai.analyzeMatch(new MatchRequest(
                cv.getText(), job.getDescription(), job.getRole(), job.getCompany(), payload.language()));
        MatchResult result = MatchScorer.score(response.value(), cv.getText());

        String jobTextHash = Hashing.sha256Hex(job.getDescription());
        Runnable apply = () -> {
            JobAnalysis analysis = analyses.findById(job.getId())
                    .orElseGet(() -> new JobAnalysis(job.getId(), task.userId()));
            analysis.replace(result, cv.getId(), cv.getLabel(), payload.language(), cv.getTextHash(), jobTextHash,
                    clock.instant());
            analyses.save(analysis);
            jobs.linkCv(task.userId(), job.getId(), cv.getId());
        };
        return new Prepared(new Outcome(result.score(), result.band()), response.usage(), apply);
    }
}
