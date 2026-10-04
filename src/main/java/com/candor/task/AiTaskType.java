package com.candor.task;

import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonValue;

public enum AiTaskType {
    /** Read company, role, location... from a pasted job ad. */
    EXTRACT_JOB,
    /** Compare a CV with a job ad, requirement by requirement. */
    ANALYZE_MATCH,
    /** Draft a cover letter from the CV, the ad and the user's notes. */
    COVER_LETTER;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static AiTaskType fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
