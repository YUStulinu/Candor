package com.candor.cv;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.candor.matching.TextMatching;

/**
 * Checks extracted CV text the way an ATS would see it. The text extracted
 * from the file is roughly what the ATS "sees": if extraction returns almost
 * nothing, the CV is very likely a scanned image or uses text-as-graphics,
 * and an ATS would reject it the same way.
 */
public final class CvHealthChecker {

    private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[a-z]{2,}", Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE = Pattern.compile("\\+?\\d[\\d\\s().-]{7,}\\d");
    private static final Pattern LINKEDIN = Pattern.compile("linkedin\\.com/", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD_SPLIT = Pattern.compile("\\s+");

    /** English and Romanian headings an ATS commonly looks for (matched on normalized text). */
    private static final Map<String, Pattern> SECTIONS = new LinkedHashMap<>();
    private static final Map<String, String> SECTION_LABELS = Map.of(
            "experience", "Experience", "education", "Education", "skills", "Skills");

    static {
        SECTIONS.put("experience", Pattern.compile(
                "\\b(work experience|professional experience|experience|employment|work history|experienta profesionala|experienta)\\b"));
        SECTIONS.put("education", Pattern.compile(
                "\\b(education|studies|academic|educatie|studii|formare profesionala)\\b"));
        SECTIONS.put("skills", Pattern.compile(
                "\\b(skills|technical skills|competencies|technologies|competente|abilitati|aptitudini|tehnologii)\\b"));
    }

    private CvHealthChecker() {
    }

    public static CvHealth check(String text) {
        String normalized = TextMatching.normalize(text);
        String trimmed = text == null ? "" : text.strip();
        int words = trimmed.isEmpty() ? 0 : WORD_SPLIT.split(trimmed).length;

        boolean hasEmail = EMAIL.matcher(trimmed).find();
        boolean hasPhone = PHONE.matcher(trimmed).find();
        boolean hasLinkedIn = LINKEDIN.matcher(trimmed).find();
        List<String> sections = SECTIONS.entrySet().stream()
                .filter(e -> e.getValue().matcher(normalized).find())
                .map(Map.Entry::getKey)
                .toList();

        List<String> warnings = new ArrayList<>();
        if (words < 150) {
            warnings.add("Very little text could be read from this file. If your CV is a scanned image or uses text "
                    + "inside graphics, ATS software can't read it either — export a text-based PDF or DOCX instead.");
        }
        if (words > 1300) {
            warnings.add("Your CV is about " + words + " words, which usually means 3+ pages. Recruiters skim; "
                    + "1–2 pages is the norm for most roles.");
        }
        if (!hasEmail) {
            warnings.add("No email address was found. Make sure it is written as plain text, not inside an image or header graphic.");
        }
        if (!hasPhone) {
            warnings.add("No phone number was found.");
        }
        for (String section : SECTIONS.keySet()) {
            if (!sections.contains(section)) {
                warnings.add("No standard \"" + SECTION_LABELS.get(section) + "\" heading was found. ATS parsers rely on "
                        + "conventional section names to sort your information.");
            }
        }
        return new CvHealth(words, hasEmail, hasPhone, hasLinkedIn, sections, List.copyOf(warnings));
    }
}
