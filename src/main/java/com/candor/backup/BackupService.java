package com.candor.backup;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.candor.ai.CoverLetterOptions;
import com.candor.analysis.JobAnalysis;
import com.candor.analysis.JobAnalysisRepository;
import com.candor.backup.BackupDocument.AnalysisEntry;
import com.candor.backup.BackupDocument.CvEntry;
import com.candor.backup.BackupDocument.HistoryEntry;
import com.candor.backup.BackupDocument.JobEntry;
import com.candor.backup.BackupDocument.LetterEntry;
import com.candor.common.ApiException;
import com.candor.common.Choices;
import com.candor.coverletter.CoverLetter;
import com.candor.coverletter.CoverLetterRepository;
import com.candor.cv.Cv;
import com.candor.cv.CvRepository;
import com.candor.cv.CvService;
import com.candor.cv.CvSummary;
import com.candor.cv.CvTextExtractor;
import com.candor.job.JobApplication;
import com.candor.job.JobInput;
import com.candor.job.JobRepository;
import com.candor.job.JobService;
import com.candor.job.JobStatus;
import com.candor.job.RestoredJob;
import com.candor.job.StatusChange;
import com.candor.job.StatusChangeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Export and import of one user's data.
 *
 * <p>Import <em>adds</em>: every record gets a fresh id, and references inside
 * the file (job → CV) are remapped to the new ids. Keeping the file's ids would
 * let a crafted file collide with — or overwrite — someone else's rows. Every
 * value is re-validated on the way in, exactly as if the user had typed it.
 */
@Service
public class BackupService {

    static final int MAX_FILE_JOBS = 2_000;
    private static final Set<String> WORK_MODES = Set.of("", "remote", "hybrid", "onsite");
    private static final Set<String> SENIORITIES = Set.of("", "intern", "junior", "mid", "senior", "lead");

    private final JobRepository jobRepository;
    private final StatusChangeRepository historyRepository;
    private final CvRepository cvRepository;
    private final JobAnalysisRepository analyses;
    private final CoverLetterRepository letters;
    private final JobService jobs;
    private final CvService cvs;
    private final JsonMapper json;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public BackupService(JobRepository jobRepository, StatusChangeRepository historyRepository,
                         CvRepository cvRepository, JobAnalysisRepository analyses, CoverLetterRepository letters,
                         JobService jobs, CvService cvs, JsonMapper json, PlatformTransactionManager txManager,
                         Clock clock) {
        this.jobRepository = jobRepository;
        this.historyRepository = historyRepository;
        this.cvRepository = cvRepository;
        this.analyses = analyses;
        this.letters = letters;
        this.jobs = jobs;
        this.cvs = cvs;
        this.json = json;
        this.transactions = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public BackupDocument export(UUID userId) {
        List<CvEntry> cvEntries = cvRepository.findByUserIdOrderByCreatedAt(userId).stream()
                .map(cv -> new CvEntry(cv.getId().toString(), cv.getLabel(), cv.getFilename(), cv.getText(),
                        cv.getHealth(), cv.isDefault(), cv.getCreatedAt()))
                .toList();

        Map<UUID, List<HistoryEntry>> history = historyRepository.findByUserIdOrderByChangedAtAscIdAsc(userId).stream()
                .collect(Collectors.groupingBy(StatusChange::getJobId,
                        Collectors.mapping(h -> new HistoryEntry(h.getStatus(), h.getChangedAt()), Collectors.toList())));
        Map<UUID, JobAnalysis> analysisByJob = analyses.findByUserId(userId).stream()
                .collect(Collectors.toMap(JobAnalysis::getJobId, Function.identity()));
        Map<UUID, CoverLetter> letterByJob = letters.findByUserId(userId).stream()
                .collect(Collectors.toMap(CoverLetter::getJobId, Function.identity()));

        List<JobEntry> jobEntries = jobRepository.findByUserIdOrderByCreatedAt(userId).stream()
                .map(job -> toEntry(job, history.getOrDefault(job.getId(), List.of()),
                        analysisByJob.get(job.getId()), letterByJob.get(job.getId())))
                .toList();
        return new BackupDocument(BackupDocument.APP, BackupDocument.VERSION, clock.instant(), cvEntries, jobEntries);
    }

    public record ImportSummary(int cvs, int jobs, int analyses, int coverLetters, int skipped) {
    }

    /** Reads either format: this platform's (version 2) or the original JobTrail's (version 1). */
    public ImportSummary importFile(UUID userId, byte[] content) {
        BackupDocument document;
        try {
            JsonNode root = json.readTree(content);
            String app = root.path("app").asString("");
            if (BackupDocument.APP.equals(app)) {
                document = json.treeToValue(root, BackupDocument.class);
            } else if (LegacyBackupReader.LEGACY_APP.equals(app)) {
                document = new LegacyBackupReader(json).read(root);
            } else {
                throw ApiException.badRequest("invalid_backup", "That file is not a Candor backup.");
            }
        } catch (JacksonException e) {
            throw ApiException.badRequest("invalid_backup", "That file isn't a valid Candor backup (it isn't valid JSON).");
        }
        BackupDocument parsed = document;
        // Explicit transaction: calling this class's own @Transactional method would bypass the proxy.
        return transactions.execute(status -> importDocument(userId, parsed));
    }

    @Transactional
    public ImportSummary importDocument(UUID userId, BackupDocument document) {
        List<CvEntry> cvEntries = document.cvs() == null ? List.of() : document.cvs();
        List<JobEntry> jobEntries = document.jobs() == null ? List.of() : document.jobs();
        if (jobEntries.size() > MAX_FILE_JOBS || jobs.count(userId) + jobEntries.size() > MAX_FILE_JOBS) {
            throw ApiException.conflict("job_limit", "Importing this file would take you over " + MAX_FILE_JOBS + " jobs.");
        }

        Map<String, Cv> cvByFileId = new HashMap<>();
        int skipped = 0;
        for (CvEntry entry : cvEntries) {
            String text = CvTextExtractor.clean(entry.text());
            if (text.isEmpty() || text.length() > 60_000 || entry.id() == null) {
                skipped++;
                continue;
            }
            String label = truncate(blankOr(entry.label(), "Imported CV"), 80);
            CvSummary created = cvs.create(userId, truncate(blankOr(entry.filename(), "cv.txt"), 255), label, text);
            cvByFileId.put(entry.id(), cvRepository.findByIdAndUserId(created.id(), userId).orElseThrow());
        }

        int jobCount = 0;
        int analysisCount = 0;
        int letterCount = 0;
        Instant now = clock.instant();
        for (JobEntry entry : jobEntries) {
            Cv cv = entry.cvId() == null ? null : cvByFileId.get(entry.cvId());
            UUID jobId = jobs.restore(userId, restored(entry, cv, now));
            if (jobId == null) {
                skipped++;
                continue;
            }
            jobCount++;

            AnalysisEntry a = entry.analysis();
            if (a != null && a.result() != null && a.result().requirements() != null) {
                Cv analysisCv = a.cvId() == null ? null : cvByFileId.get(a.cvId());
                JobAnalysis analysis = new JobAnalysis(jobId, userId);
                analysis.replace(a.result(), analysisCv == null ? null : analysisCv.getId(),
                        truncate(blankOr(a.cvLabel(), analysisCv == null ? "Deleted CV" : analysisCv.getLabel()), 80),
                        Choices.oneOf(a.language(), Set.of("auto", "en", "ro"), "auto"),
                        hashOrMismatch(a.cvTextHash()), hashOrMismatch(a.jobTextHash()),
                        a.createdAt() == null ? now : a.createdAt());
                analyses.save(analysis);
                analysisCount++;
            }

            LetterEntry l = entry.coverLetter();
            if (l != null && l.letter() != null && !l.letter().isBlank()) {
                Cv letterCv = l.cvId() == null ? null : cvByFileId.get(l.cvId());
                CoverLetterOptions options = (l.options() == null ? CoverLetterOptions.defaults() : l.options()).normalized();
                CoverLetter letter = new CoverLetter(jobId, userId, l.updatedAt() == null ? now : l.updatedAt());
                letter.replace(truncate(blankOr(l.subject(), ""), 300), truncate(l.letter().strip(), 20_000),
                        new CoverLetterOptions(options.tone(), options.length(), options.language(),
                                truncate(options.hiringManager(), 200), truncate(options.notes(), 2000)),
                        letterCv == null ? null : letterCv.getId(),
                        l.uncheckedNumbers() == null ? List.of() : l.uncheckedNumbers().stream().limit(50).toList(),
                        l.updatedAt() == null ? now : l.updatedAt());
                letters.save(letter);
                letterCount++;
            }
        }
        return new ImportSummary(cvByFileId.size(), jobCount, analysisCount, letterCount, skipped);
    }

    private static RestoredJob restored(JobEntry e, Cv cv, Instant now) {
        String link = blankOr(e.link(), "").strip();
        String language = blankOr(e.language(), "").toLowerCase(Locale.ROOT);
        JobInput fields = new JobInput(
                truncate(blankOr(e.company(), ""), 120),
                truncate(blankOr(e.role(), ""), 160),
                truncate(blankOr(e.location(), ""), 120),
                Choices.oneOf(e.workMode(), WORK_MODES, ""),
                truncate(blankOr(e.salary(), ""), 80),
                Choices.oneOf(e.seniority(), SENIORITIES, ""),
                link.matches("https?://\\S+") ? truncate(link, 1000) : "",
                truncate(blankOr(e.contact(), ""), 200),
                truncate(blankOr(e.notes(), ""), 20_000),
                truncate(blankOr(e.description(), ""), 40_000),
                language.matches("[a-z]{2}") ? language : "",
                null, null, null, null);
        List<RestoredJob.Move> history = e.history() == null ? List.of() : e.history().stream()
                .filter(h -> h.status() != null)
                .map(h -> new RestoredJob.Move(h.status(), h.at() == null ? now : h.at()))
                .sorted(Comparator.comparing(RestoredJob.Move::at))
                .limit(200)
                .toList();
        double order = Double.isFinite(e.order()) ? e.order() : 0;
        return new RestoredJob(fields, e.status() == null ? JobStatus.SAVED : e.status(), order,
                e.appliedOn(), e.followUpOn(), cv == null ? null : cv.getId(),
                e.createdAt() == null ? now : e.createdAt(), new ArrayList<>(history));
    }

    private JobEntry toEntry(JobApplication job, List<HistoryEntry> history, JobAnalysis analysis, CoverLetter letter) {
        AnalysisEntry analysisEntry = analysis == null ? null : new AnalysisEntry(analysis.getResult(),
                analysis.getCvId() == null ? null : analysis.getCvId().toString(), analysis.getCvLabel(),
                analysis.getLanguage(), analysis.getCvTextHash(), analysis.getJobTextHash(), analysis.getCreatedAt());
        LetterEntry letterEntry = letter == null ? null : new LetterEntry(letter.getSubject(), letter.getBody(),
                letter.getOptions(), letter.getCvId() == null ? null : letter.getCvId().toString(),
                letter.getUncheckedNumbers(), letter.getUpdatedAt());
        return new JobEntry(job.getId().toString(), job.getCompany(), job.getRole(), job.getLocation(),
                job.getWorkMode(), job.getSalary(), job.getSeniority(), job.getLink(), job.getContact(), job.getNotes(),
                job.getDescription(), job.getLanguage(), job.getStatus(), job.getSortOrder(), job.getAppliedOn(),
                job.getFollowUpOn(), job.getCvId() == null ? null : job.getCvId().toString(), job.getCreatedAt(),
                history, analysisEntry, letterEntry);
    }

    private static String hashOrMismatch(String hash) {
        return hash != null && hash.matches("[0-9a-f]{64}") ? hash : LegacyBackupReader.MISMATCH;
    }

    private static String blankOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
