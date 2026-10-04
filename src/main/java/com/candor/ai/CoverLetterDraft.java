package com.candor.ai;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/** A generated cover letter. Also the JSON schema Claude answers in. */
public record CoverLetterDraft(
        @JsonPropertyDescription("A short email subject line for sending this application")
        String subject,
        @JsonPropertyDescription("The full letter; separate paragraphs with a blank line")
        String letter) {
}
