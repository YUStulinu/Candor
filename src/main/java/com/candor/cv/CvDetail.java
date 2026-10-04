package com.candor.cv;

import java.time.Instant;
import java.util.UUID;

/** A CV with its extracted text, for the "check extracted text" editor. */
public record CvDetail(UUID id, String label, String filename, String text, CvHealth health, boolean isDefault,
                       Instant createdAt, Instant updatedAt) {

    static CvDetail of(Cv cv) {
        return new CvDetail(cv.getId(), cv.getLabel(), cv.getFilename(), cv.getText(), cv.getHealth(),
                cv.isDefault(), cv.getCreatedAt(), cv.getUpdatedAt());
    }
}
