package com.candor.ai;

import java.util.Set;

import com.candor.common.Choices;
import jakarta.validation.constraints.Size;

/**
 * How the user wants their letter written. Unknown values fall back to the
 * defaults instead of failing, so an old saved letter never breaks a new release.
 */
public record CoverLetterOptions(
        String tone,
        String length,
        String language,
        @Size(max = 200, message = "The name of the person you're writing to can be at most 200 characters.")
        String hiringManager,
        @Size(max = 2000, message = "Your notes for the letter can be at most 2000 characters.")
        String notes) {

    private static final Set<String> TONES = Set.of("professional", "warm", "concise", "enthusiastic");
    private static final Set<String> LENGTHS = Set.of("short", "standard", "long");
    private static final Set<String> LANGUAGES = Set.of("auto", "en", "ro");

    public static CoverLetterOptions defaults() {
        return new CoverLetterOptions("professional", "standard", "auto", "", "");
    }

    /** Same options with every value valid and trimmed. */
    public CoverLetterOptions normalized() {
        return new CoverLetterOptions(
                Choices.oneOf(tone, TONES, "professional"),
                Choices.oneOf(length, LENGTHS, "standard"),
                Choices.oneOf(language, LANGUAGES, "auto"),
                hiringManager == null ? "" : hiringManager.strip(),
                notes == null ? "" : notes.strip());
    }
}
