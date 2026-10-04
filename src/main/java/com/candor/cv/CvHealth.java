package com.candor.cv;

import java.util.List;

/**
 * What an applicant tracking system would make of a CV file: how much text it
 * could read, whether contact details and standard section headings are there,
 * and plain-language warnings for whatever would trip it up.
 */
public record CvHealth(
        int words,
        boolean hasEmail,
        boolean hasPhone,
        boolean hasLinkedIn,
        List<String> sections,
        List<String> warnings) {
}
