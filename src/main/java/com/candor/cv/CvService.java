package com.candor.cv;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.candor.common.ApiException;
import com.candor.common.Ids;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CvService {

    static final int MAX_CVS_PER_USER = 20;
    static final int MIN_TEXT_FOR_AI = 50;

    private final CvRepository cvs;
    private final CvTextExtractor extractor;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public CvService(CvRepository cvs, CvTextExtractor extractor, PlatformTransactionManager txManager, Clock clock) {
        this.cvs = cvs;
        this.extractor = extractor;
        this.transactions = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<CvSummary> list(UUID userId) {
        return cvs.summaries(userId);
    }

    @Transactional(readOnly = true)
    public CvDetail get(UUID userId, UUID cvId) {
        return CvDetail.of(find(userId, cvId));
    }

    /**
     * Reads the file, checks it, and stores the text. Extraction happens before
     * the transaction opens: parsing a PDF can take a while and needs no database.
     * (The transaction is explicit: a call to this class's own @Transactional
     * method would bypass the proxy, and with it the transaction.)
     */
    public CvSummary upload(UUID userId, byte[] content, String filename, String label) {
        String text = extractor.extract(content, filename);
        String safeFilename = sanitizeFilename(filename);
        String finalLabel = label == null || label.isBlank() ? stripExtension(safeFilename) : label.strip();
        return transactions.execute(status -> create(userId, safeFilename, truncate(finalLabel, 80), text));
    }

    @Transactional
    public CvSummary create(UUID userId, String filename, String label, String text) {
        if (cvs.countByUserId(userId) >= MAX_CVS_PER_USER) {
            throw ApiException.conflict("cv_limit", "You can keep up to " + MAX_CVS_PER_USER
                    + " CV versions. Delete one you no longer use first.");
        }
        boolean first = cvs.findFirstByUserIdAndIsDefaultTrue(userId).isEmpty();
        Cv cv = new Cv(Ids.newId(), userId, label, filename, text, first, clock.instant());
        return CvSummary.of(cvs.save(cv));
    }

    public record CvUpdate(String label, Boolean isDefault, String text) {
    }

    @Transactional
    public CvSummary update(UUID userId, UUID cvId, CvUpdate update) {
        Instant now = clock.instant();
        if (Boolean.TRUE.equals(update.isDefault())) {
            cvs.clearDefault(userId);
        }
        Cv cv = find(userId, cvId);
        if (update.label() != null && !update.label().isBlank()) {
            cv.rename(update.label().strip(), now);
        }
        if (Boolean.TRUE.equals(update.isDefault())) {
            cv.setDefault(true, now);
        }
        if (update.text() != null) {
            // Lets the user fix text the parser got wrong; later analyses use the corrected version.
            String text = CvTextExtractor.requireLength(CvTextExtractor.clean(update.text()));
            if (text.isEmpty()) {
                throw ApiException.badRequest("no_text", "The CV text can't be empty.");
            }
            cv.replaceText(text, now);
        }
        return CvSummary.of(cv);
    }

    /** Deletes a CV. Analyses made with it stay; they are just marked as based on a deleted CV. */
    @Transactional
    public void delete(UUID userId, UUID cvId) {
        Cv cv = find(userId, cvId);
        boolean wasDefault = cv.isDefault();
        cvs.delete(cv);
        cvs.flush();
        if (wasDefault) {
            cvs.findFirstByUserIdOrderByCreatedAt(userId).ifPresent(next -> next.setDefault(true, clock.instant()));
        }
    }

    /** The CV an AI task should use: the one asked for, or the user's default. */
    @Transactional(readOnly = true)
    public Cv requireForAi(UUID userId, UUID cvId) {
        Cv cv = cvId != null
                ? find(userId, cvId)
                : cvs.findFirstByUserIdAndIsDefaultTrue(userId)
                        .or(() -> cvs.findFirstByUserIdOrderByCreatedAt(userId))
                        .orElseThrow(() -> ApiException.badRequest("no_cv",
                                "Upload your CV first (CVs tab), then run this again."));
        if (cv.getText().strip().length() < MIN_TEXT_FOR_AI) {
            throw ApiException.badRequest("cv_too_short",
                    "That CV has almost no readable text. Check it in the CVs tab.");
        }
        return cv;
    }

    @Transactional(readOnly = true)
    public Optional<Cv> findOptional(UUID userId, UUID cvId) {
        return cvId == null ? Optional.empty() : cvs.findByIdAndUserId(cvId, userId);
    }

    private Cv find(UUID userId, UUID cvId) {
        return cvs.findByIdAndUserId(cvId, userId).orElseThrow(() -> ApiException.notFound("CV"));
    }

    static String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "cv";
        }
        String name = filename.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);           // no client-side paths
        name = name.replaceAll("[\\p{Cntrl}]", "").strip();
        return name.isEmpty() ? "cv" : truncate(name, 255);
    }

    private static String stripExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(0, dot) : filename;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
