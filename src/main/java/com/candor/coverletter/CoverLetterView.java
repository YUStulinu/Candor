package com.candor.coverletter;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.candor.ai.CoverLetterOptions;

public record CoverLetterView(String subject, String letter, CoverLetterOptions options, UUID cvId,
                              List<String> uncheckedNumbers, Instant updatedAt) {

    static CoverLetterView of(CoverLetter letter) {
        return new CoverLetterView(letter.getSubject(), letter.getBody(), letter.getOptions(), letter.getCvId(),
                letter.getUncheckedNumbers(), letter.getUpdatedAt());
    }
}
