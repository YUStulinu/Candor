package com.candor.coverletter;

import java.util.List;
import java.util.stream.IntStream;

import com.candor.ai.CoverLetterOptions;
import com.candor.matching.MatchResult;
import com.candor.matching.MatchResult.Band;
import com.candor.matching.MatchResult.Breakdown;
import com.candor.matching.MatchResult.Category;
import com.candor.matching.MatchResult.Importance;
import com.candor.matching.MatchResult.Requirement;
import com.candor.matching.MatchResult.Status;
import com.candor.matching.MatchResult.Tally;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CoverLetterChecksTest {

    private static CoverLetterOptions notes(String notes) {
        return new CoverLetterOptions("professional", "standard", "auto", "", notes).normalized();
    }

    @Test
    void figuresBackedByTheCvOrTheUsersNotesAreNotFlagged() {
        String letter = "I led a team of 6 engineers and cut build times by 30%.";
        String cv = "Team lead for a team of 6 engineers.";
        assertThat(CoverLetterService.uncheckedNumbers(letter, cv, notes("Build times dropped 30% after my change")))
                .isEmpty();
        assertThat(CoverLetterService.uncheckedNumbers(letter, cv, notes(""))).containsExactly("30");
    }

    @Test
    void withoutCvTextNothingCanBeCheckedSoNothingIsFlagged() {
        assertThat(CoverLetterService.uncheckedNumbers("12 years of experience", "", notes(""))).isEmpty();
    }

    private static Requirement req(String name, Importance importance, Status status, String evidence) {
        return new Requirement(name, Category.HARD_SKILL, importance, status, evidence, List.of(), "");
    }

    private static MatchResult result(List<Requirement> requirements) {
        Tally none = new Tally(0, 0, 0, 0);
        return new MatchResult(50, Band.FAIR, new Breakdown(none, none), requirements, List.of(), List.of(),
                List.of(), List.of(), "", List.of(), List.of());
    }

    @Test
    void onlyVerifiedRequiredMatchesAreSellingPointsAndTheirQuotesAreKept() {
        List<String> points = CoverLetterHandler.strongestMatches(result(List.of(
                req("Java", Importance.REQUIRED, Status.MATCH, "5 years of Java"),
                req("SQL", Importance.REQUIRED, Status.MATCH, ""),
                req("Docker", Importance.REQUIRED, Status.PARTIAL, "used containers"),
                req("Kotlin", Importance.PREFERRED, Status.MATCH, "Kotlin side project"),
                req("AWS", Importance.REQUIRED, Status.MISSING, ""))));
        assertThat(points).containsExactly("Java (CV: \"5 years of Java\")", "SQL");
    }

    @Test
    void atMostEightSellingPointsAreUsed() {
        List<Requirement> many = IntStream.range(0, 12)
                .mapToObj(i -> req("Skill " + i, Importance.REQUIRED, Status.MATCH, ""))
                .toList();
        assertThat(CoverLetterHandler.strongestMatches(result(many)))
                .hasSize(8)
                .startsWith("Skill 0")
                .endsWith("Skill 7");
    }

    @Test
    void optionsFallBackToValidChoicesAndAreTrimmed() {
        CoverLetterOptions o = new CoverLetterOptions("sarcastic", null, "fr", "  Ana Pop ", "\n notes \n")
                .normalized();
        assertThat(o).isEqualTo(new CoverLetterOptions("professional", "standard", "auto", "Ana Pop", "notes"));
        CoverLetterOptions valid = new CoverLetterOptions("warm", "short", "ro", null, null).normalized();
        assertThat(valid).isEqualTo(new CoverLetterOptions("warm", "short", "ro", "", ""));
        assertThat(CoverLetterOptions.defaults().normalized()).isEqualTo(CoverLetterOptions.defaults());
    }
}
