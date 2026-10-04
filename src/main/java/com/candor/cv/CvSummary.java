package com.candor.cv;

import java.time.Instant;
import java.util.UUID;

/** A CV as listed: everything except the full text, which is fetched only when asked for. */
public record CvSummary(UUID id, String label, String filename, CvHealth health, boolean isDefault,
                        Instant createdAt, Instant updatedAt) {

    static CvSummary of(Cv cv) {
        return new CvSummary(cv.getId(), cv.getLabel(), cv.getFilename(), cv.getHealth(), cv.isDefault(),
                cv.getCreatedAt(), cv.getUpdatedAt());
    }
}
