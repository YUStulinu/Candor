package com.candor.coverletter;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.candor.ai.AiGateway;
import com.candor.ai.AiGateway.AiResponse;
import com.candor.ai.AiGateway.CoverLetterRequest;
import com.candor.ai.CoverLetterDraft;
import com.candor.ai.CoverLetterOptions;
import com.candor.analysis.AnalysisService;
import com.candor.cv.Cv;
import com.candor.cv.CvService;
import com.candor.job.JobApplication;
import com.candor.job.JobService;
import com.candor.matching.MatchResult;
import com.candor.task.AiTaskHandler;
import com.candor.task.AiTaskType;
import com.candor.task.ClaimedTask;
import com.candor.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes a cover letter. When the job has an analysis made with the same CV,
 * its verified required matches (with their CV quotes) are handed to the
 * model as the strongest selling points, so the letter leans on real evidence.
 */
@Component
class CoverLetterHandler implements AiTaskHandler {

    record Payload(UUID cvId, CoverLetterOptions options) {
    }

    record Outcome(String subject, int words, List<String> uncheckedNumbers) {
    }

    private final AiGateway ai;
    private final JobService jobs;
    private final CvService cvs;
    private final AnalysisService analyses;
    private final CoverLetterRepository letters;
    private final JsonMapper json;
    private final Clock clock;

    CoverLetterHandler(AiGateway ai, JobService jobs, CvService cvs, AnalysisService analyses,
                       CoverLetterRepository letters, JsonMapper json, Clock clock) {
        this.ai = ai;
        this.jobs = jobs;
        this.cvs = cvs;
        this.analyses = analyses;
        this.letters = letters;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public AiTaskType type() {
        return AiTaskType.COVER_LETTER;
    }

    @Override
    public Prepared prepare(ClaimedTask task) {
        Payload payload = json.readValue(task.payload(), Payload.class);
        CoverLetterOptions options = payload.options().normalized();
        JobApplication job = jobs.require(task.userId(), task.jobId());
        JobService.requireDescription(job);
        Cv cv = cvs.findOptional(task.userId(), payload.cvId()).orElseThrow(() ->
                new TaskRejectedException("cv_deleted", "The CV chosen for this letter was deleted. Pick another one."));

        List<String> verifiedMatches = analyses.find(task.userId(), job.getId())
                .filter(a -> cv.getId().equals(a.getCvId()))
                .map(a -> strongestMatches(a.getResult()))
                .orElse(List.of());

        AiResponse<CoverLetterDraft> response = ai.writeCoverLetter(new CoverLetterRequest(
                cv.getText(), job.getDescription(), job.getRole(), job.getCompany(), options, verifiedMatches));
        String subject = response.value().subject() == null ? "" : response.value().subject().strip();
        String body = response.value().letter().strip();
        List<String> unchecked = CoverLetterService.uncheckedNumbers(body, cv.getText(), options);

        Runnable apply = () -> {
            CoverLetter letter = letters.findById(job.getId())
                    .orElseGet(() -> new CoverLetter(job.getId(), task.userId(), clock.instant()));
            letter.replace(truncate(subject, 300), body, options, cv.getId(), unchecked, clock.instant());
            letters.save(letter);
            jobs.linkCv(task.userId(), job.getId(), cv.getId());
        };
        int words = body.isEmpty() ? 0 : body.split("\\s+").length;
        return new Prepared(new Outcome(subject, words, unchecked), response.usage(), apply);
    }

    static List<String> strongestMatches(MatchResult result) {
        return result.requirements().stream()
                .filter(r -> r.status() == MatchResult.Status.MATCH && r.importance() == MatchResult.Importance.REQUIRED)
                .limit(8)
                .map(r -> r.evidence().isEmpty() ? r.name() : r.name() + " (CV: \"" + r.evidence() + "\")")
                .toList();
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
