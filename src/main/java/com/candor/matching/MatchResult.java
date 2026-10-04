package com.candor.matching;

import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * The verified analysis shown to the user. Every "you have this" in here has
 * been checked against the CV text, and the score comes from a fixed formula.
 * Its JSON shape is the same as the original JobTrail's, so old backups import as-is.
 */
public record MatchResult(
        int score,
        Band band,
        Breakdown byImportance,
        List<Requirement> requirements,
        List<String> keywordsToAdd,
        List<String> strengths,
        List<Gap> gaps,
        List<BulletSuggestion> bulletSuggestions,
        String tailoredSummary,
        List<String> summaryUncheckedNumbers,
        List<String> atsTips) {

    public record Requirement(
            String name,
            Category category,
            Importance importance,
            Status status,
            String evidence,
            List<String> aliases,
            String note) {
    }

    public record Gap(String requirement, String advice) {
    }

    public record BulletSuggestion(String original, String improved, String reason) {
    }

    public record Breakdown(Tally required, Tally preferred) {
    }

    public record Tally(int total, int match, int partial, int missing) {
    }

    public enum Status {
        MATCH, PARTIAL, MISSING;

        @JsonValue
        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Status parse(String value) {
            for (Status s : values()) {
                if (s.code().equals(value)) {
                    return s;
                }
            }
            return MISSING;
        }
    }

    public enum Importance {
        REQUIRED, PREFERRED;

        @JsonValue
        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Importance parse(String value) {
            return "preferred".equals(value) ? PREFERRED : REQUIRED;
        }
    }

    public enum Category {
        HARD_SKILL, TOOL, QUALIFICATION, DOMAIN, SOFT_SKILL;

        @JsonValue
        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Category parse(String value) {
            for (Category c : values()) {
                if (c.code().equals(value)) {
                    return c;
                }
            }
            return HARD_SKILL;
        }
    }

    public enum Band {
        STRONG, GOOD, FAIR, WEAK;

        @JsonValue
        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Band forScore(int score) {
            if (score >= 80) {
                return STRONG;
            }
            if (score >= 65) {
                return GOOD;
            }
            if (score >= 45) {
                return FAIR;
            }
            return WEAK;
        }
    }
}
