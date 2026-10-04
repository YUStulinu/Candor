package com.candor.matching;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * What the AI claims about a CV versus a job ad, before any of it is checked.
 * This record is also the JSON schema Claude must answer in (structured
 * outputs), so the field descriptions double as instructions to the model.
 * Nothing here is trusted: {@link MatchScorer} verifies it against the CV text.
 */
public record MatchDraft(
        @JsonPropertyDescription("10 to 25 distinct requirements from the job ad")
        List<RequirementClaim> requirements,
        @JsonPropertyDescription("Why this candidate fits, each point grounded in something specific from the CV")
        List<String> strengths,
        @JsonPropertyDescription("The most important missing or partial requirements, with honest advice")
        List<GapClaim> gaps,
        @JsonPropertyDescription("Up to 5 rewrites of existing CV lines")
        List<RewriteClaim> bulletSuggestions,
        @JsonPropertyDescription("A 2-3 sentence professional summary for the top of the CV, tailored to this job")
        String tailoredSummary,
        @JsonPropertyDescription("At most 5 specific tips about how this CV is written or structured")
        List<String> atsTips) {

    public record RequirementClaim(
            @JsonPropertyDescription("The requirement, using the job ad's own wording")
            String name,
            @JsonPropertyDescription("One of: hard_skill, tool, qualification, domain, soft_skill")
            String category,
            @JsonPropertyDescription("One of: required, preferred")
            String importance,
            @JsonPropertyDescription("One of: match, partial, missing")
            String status,
            @JsonPropertyDescription("Short VERBATIM quote from the CV proving it, max 12 words; empty string if missing")
            String evidence,
            @JsonPropertyDescription("Other spellings or abbreviations an ATS might see")
            List<String> aliases) {
    }

    public record GapClaim(
            @JsonPropertyDescription("A missing or partial requirement")
            String requirement,
            @JsonPropertyDescription("Honest, practical advice for handling it")
            String advice) {
    }

    public record RewriteClaim(
            @JsonPropertyDescription("An exact line copied from the CV")
            String original,
            @JsonPropertyDescription("The rewritten line")
            String improved,
            @JsonPropertyDescription("What changed and why")
            String reason) {
    }
}
