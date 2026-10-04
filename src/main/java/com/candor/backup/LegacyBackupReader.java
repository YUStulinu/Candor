package com.candor.backup;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.candor.ai.CoverLetterOptions;
import com.candor.backup.BackupDocument.AnalysisEntry;
import com.candor.backup.BackupDocument.CvEntry;
import com.candor.backup.BackupDocument.HistoryEntry;
import com.candor.backup.BackupDocument.JobEntry;
import com.candor.backup.BackupDocument.LetterEntry;
import com.candor.common.Hashing;
import com.candor.cv.CvTextExtractor;
import com.candor.job.JobStatus;
import com.candor.matching.MatchResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a backup made by the original single-user JobTrail (Node.js, version 1)
 * into the current format, so people can bring their data over.
 *
 * <p>Old analyses carried a 32-bit djb2 fingerprint of the CV and job ad they
 * were made from. If those still match the texts in the backup, the analysis
 * is carried over as current (with SHA-256 fingerprints); if not, it is kept
 * but will show as out of date.
 */
final class LegacyBackupReader {

    static final String LEGACY_APP = "jobtrail";
    /** A fingerprint no text can have: marks an imported analysis as out of date. */
    static final String MISMATCH = "0".repeat(64);

    private final JsonMapper json;

    LegacyBackupReader(JsonMapper json) {
        this.json = json;
    }

    BackupDocument read(JsonNode root) {
        Map<String, String> cvTexts = new HashMap<>();
        List<CvEntry> cvs = new ArrayList<>();
        for (JsonNode cv : root.path("cvs")) {
            String id = text(cv, "id");
            String cvText = text(cv, "text");
            cvTexts.put(id, cvText);
            cvs.add(new CvEntry(id, text(cv, "label"), text(cv, "filename"), cvText, null,
                    cv.path("isDefault").asBoolean(false), instant(cv, "createdAt")));
        }

        List<JobEntry> jobs = new ArrayList<>();
        for (JsonNode job : root.path("jobs")) {
            String description = text(job, "description");
            List<HistoryEntry> history = new ArrayList<>();
            for (JsonNode move : job.path("history")) {
                JobStatus status = status(text(move, "status"));
                if (status != null) {
                    history.add(new HistoryEntry(status, instant(move, "at")));
                }
            }
            JobStatus status = status(text(job, "status"));
            jobs.add(new JobEntry(
                    text(job, "id"), text(job, "company"), text(job, "role"), text(job, "location"),
                    text(job, "workMode"), text(job, "salary"), text(job, "seniority"), text(job, "link"),
                    text(job, "contact"), text(job, "notes"), description, text(job, "language"),
                    status == null ? JobStatus.SAVED : status,
                    job.path("order").asDouble(0),
                    date(job, "appliedAt"), date(job, "followUpDate"),
                    blankToNull(text(job, "cvId")), instant(job, "createdAt"), history,
                    analysis(job.path("analysis"), description, cvTexts),
                    letter(job.path("coverLetter"))));
        }
        return new BackupDocument(LEGACY_APP, 1, null, cvs, jobs);
    }

    private AnalysisEntry analysis(JsonNode node, String description, Map<String, String> cvTexts) {
        if (!node.isObject() || !node.path("requirements").isArray()) {
            return null;
        }
        MatchResult result = json.treeToValue(node, MatchResult.class);
        String cvId = blankToNull(text(node, "cvId"));
        String cvText = cvId == null ? null : cvTexts.get(cvId);

        // Old fingerprints are checked against the texts as the old app stored them; the new ones
        // are taken of the texts as this app stores them (cleaned CV, trimmed job ad).
        String cvHash = cvText != null && Hashing.legacyDjb2Base36(cvText).equals(text(node, "cvHash"))
                ? Hashing.sha256Hex(CvTextExtractor.clean(cvText)) : MISMATCH;
        String jobHash = Hashing.legacyDjb2Base36(description).equals(text(node, "jobHash"))
                ? Hashing.sha256Hex(description.strip()) : MISMATCH;
        return new AnalysisEntry(result, cvId, text(node, "cvLabel"), text(node, "language"), cvHash, jobHash,
                instant(node, "createdAt"));
    }

    private LetterEntry letter(JsonNode node) {
        if (!node.isObject() || text(node, "letter").isBlank()) {
            return null;
        }
        JsonNode o = node.path("options");
        CoverLetterOptions options = new CoverLetterOptions(text(o, "tone"), text(o, "length"), text(o, "language"),
                text(o, "hiringManager"), text(o, "notes"));
        List<String> unchecked = new ArrayList<>();
        node.path("uncheckedNumbers").forEach(n -> unchecked.add(n.asString("")));
        return new LetterEntry(text(node, "subject"), text(node, "letter"), options,
                blankToNull(text(node, "cvId")), unchecked, instant(node, "updatedAt"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isValueNode() ? value.asString("") : "";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static JobStatus status(String code) {
        try {
            return code.isBlank() ? null : JobStatus.fromCode(code.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    private static Instant instant(JsonNode node, String field) {
        try {
            String value = text(node, field);
            return value.isBlank() ? null : Instant.parse(value);
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static LocalDate date(JsonNode node, String field) {
        try {
            String value = text(node, field);
            return value.isBlank() ? null : LocalDate.parse(value);
        } catch (RuntimeException invalid) {
            return null;
        }
    }
}
