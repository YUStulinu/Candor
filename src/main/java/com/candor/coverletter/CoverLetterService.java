package com.candor.coverletter;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.candor.ai.CoverLetterOptions;
import com.candor.common.ApiException;
import com.candor.cv.Cv;
import com.candor.cv.CvService;
import com.candor.job.JobApplication;
import com.candor.job.JobService;
import com.candor.matching.TextMatching;
import com.candor.task.AiTaskService;
import com.candor.task.AiTaskType;
import com.candor.task.AiTaskView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CoverLetterService {

    private final JobService jobs;
    private final CvService cvs;
    private final CoverLetterRepository letters;
    private final AiTaskService tasks;
    private final Clock clock;

    public CoverLetterService(JobService jobs, CvService cvs, CoverLetterRepository letters, AiTaskService tasks,
                              Clock clock) {
        this.jobs = jobs;
        this.cvs = cvs;
        this.letters = letters;
        this.tasks = tasks;
        this.clock = clock;
    }

    @Transactional
    public AiTaskView request(UUID userId, UUID jobId, UUID cvId, CoverLetterOptions options) {
        JobApplication job = jobs.require(userId, jobId);
        JobService.requireDescription(job);
        Cv cv = cvs.requireForAi(userId, cvId);
        CoverLetterOptions normalized = (options == null ? CoverLetterOptions.defaults() : options).normalized();
        return tasks.enqueue(userId, AiTaskType.COVER_LETTER, jobId,
                new CoverLetterHandler.Payload(cv.getId(), normalized));
    }

    @Transactional(readOnly = true)
    public Optional<CoverLetterView> view(UUID userId, UUID jobId) {
        return letters.findByJobIdAndUserId(jobId, userId).map(CoverLetterView::of);
    }

    /** Saves the user's own edits, and re-checks the figures in the edited text. */
    @Transactional
    public CoverLetterView saveEdits(UUID userId, UUID jobId, String subject, String body, CoverLetterOptions options) {
        CoverLetter letter = letters.findByJobIdAndUserId(jobId, userId)
                .orElseThrow(() -> ApiException.notFound("Cover letter"));
        CoverLetterOptions normalized = (options == null ? letter.getOptions() : options).normalized();
        String cvText = cvs.findOptional(userId, letter.getCvId()).map(cv -> cv.getText()).orElse("");
        letter.replace(subject == null ? "" : subject.strip(), body.strip(), normalized, letter.getCvId(),
                uncheckedNumbers(body, cvText, normalized), clock.instant());
        return CoverLetterView.of(letter);
    }

    /** Numbers the letter states that the CV and the user's notes don't back up. */
    static List<String> uncheckedNumbers(String letter, String cvText, CoverLetterOptions options) {
        if (cvText.isEmpty()) {
            return List.of();
        }
        return TextMatching.numbersNotIn(letter, cvText + "\n" + options.notes());
    }
}
