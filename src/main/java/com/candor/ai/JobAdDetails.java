package com.candor.ai;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/** Details read from a pasted job ad. Also the JSON schema Claude answers in. */
public record JobAdDetails(
        @JsonPropertyDescription("Company name, or empty string if not stated")
        String company,
        @JsonPropertyDescription("Job title as written in the ad")
        String role,
        @JsonPropertyDescription("City/country as written, or empty string")
        String location,
        @JsonPropertyDescription("One of: remote, hybrid, onsite — or empty string if not stated")
        String workMode,
        @JsonPropertyDescription("Salary or range exactly as written, or empty string")
        String salary,
        @JsonPropertyDescription("One of: intern, junior, mid, senior, lead — or empty string if not stated")
        String seniority,
        @JsonPropertyDescription("ISO 639-1 code of the language the ad is written in, e.g. en, ro")
        String language) {
}
