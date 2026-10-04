package com.candor.matching;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.candor.matching.MatchDraft.RequirementClaim;
import com.candor.matching.MatchDraft.RewriteClaim;
import com.candor.matching.MatchResult.Band;
import com.candor.matching.MatchResult.Category;
import com.candor.matching.MatchResult.Importance;
import com.candor.matching.MatchResult.Requirement;
import com.candor.matching.MatchResult.Status;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MatchScorerTest {

    private static final String CV =
            "Frontend Developer. Built dashboards in React and TypeScript. Tests with Jest. Databases: MySQL.";

    private static RequirementClaim claim(String name, String importance, String status, String evidence,
                                          String... aliases) {
        return new RequirementClaim(name, "hard_skill", importance, status, evidence, List.of(aliases));
    }

    private static MatchDraft draft(List<RequirementClaim> requirements, List<RewriteClaim> rewrites, String summary) {
        return new MatchDraft(requirements, List.of("Strong React background"), List.of(), rewrites, summary, List.of());
    }

    @Test
    void correctsTheAiInBothDirectionsAndScoresDeterministically() {
        MatchDraft draft = draft(List.of(
                        claim("React", "required", "match", "dashboards in React and TypeScript"),
                        claim("TypeScript", "required", "missing", null),
                        claim("Kubernetes", "required", "match", "Deployed services on Kubernetes"),
                        claim("PostgreSQL", "preferred", "partial", "Databases: MySQL"),
                        claim("GraphQL", "preferred", "missing", ""),
                        claim("react", "required", "match", "React")),
                List.of(new RewriteClaim("Built dashboards in React and TypeScript.", "Built React/TypeScript dashboards.", ""),
                        new RewriteClaim("Managed a budget of 2M EUR", "...", "")),
                "Frontend developer with 5 years of React.");

        MatchResult result = MatchScorer.score(draft, CV);
        Map<String, Status> status = result.requirements().stream()
                .collect(Collectors.toMap(Requirement::name, Requirement::status));

        assertThat(result.requirements()).as("duplicate requirement removed").hasSize(5);
        assertThat(status.get("TypeScript")).as("the AI missed it; the CV has it").isEqualTo(Status.MATCH);
        assertThat(status.get("Kubernetes")).as("claimed with invented evidence").isEqualTo(Status.PARTIAL);
        assertThat(find(result, "Kubernetes").evidence()).as("an invented quote is never shown").isEmpty();
        assertThat(find(result, "Kubernetes").note()).isEqualTo(MatchScorer.NOTE_UNCONFIRMED);
        assertThat(find(result, "TypeScript").note()).isEqualTo(MatchScorer.NOTE_FOUND);
        assertThat(result.bulletSuggestions()).as("a rewrite of a line not in the CV is dropped").hasSize(1);
        assertThat(result.summaryUncheckedNumbers()).containsExactly("5");
        assertThat(result.keywordsToAdd()).containsExactly("GraphQL");
        // required (weight 3): 1 + 1 + 0.5 = 2.5 of 3 -> 7.5 / 9; preferred (weight 1): 0.5 of 2 -> 8 / 11
        assertThat(result.score()).isEqualTo(73);
        assertThat(result.band()).isEqualTo(Band.GOOD);
        assertThat(MatchScorer.score(draft, CV)).as("same input, same result").isEqualTo(result);
    }

    @Test
    void anAliasCountsAsTheTermItself() {
        MatchResult result = MatchScorer.score(draft(List.of(
                claim("Continuous delivery", "required", "missing", "", "CI/CD")), List.of(), ""),
                "Set up CI/CD with GitHub Actions.");

        assertThat(result.requirements().getFirst().status()).isEqualTo(Status.MATCH);
        assertThat(result.requirements().getFirst().evidence()).isEqualTo("CI/CD");
    }

    @Test
    void cleansUnknownValuesFromTheModel() {
        RequirementClaim odd = new RequirementClaim("  Rust ", "language", "MUST", "maybe", "  ",
                List.of("", "rustlang", "a", "b", "c", "d", "e", "f"));

        Requirement r = MatchScorer.score(draft(List.of(odd), List.of(), null), CV).requirements().getFirst();

        assertThat(r.name()).isEqualTo("Rust");
        assertThat(r.category()).isEqualTo(Category.HARD_SKILL);
        assertThat(r.importance()).isEqualTo(Importance.REQUIRED);
        assertThat(r.status()).isEqualTo(Status.MISSING);
        assertThat(r.aliases()).hasSize(MatchScorer.MAX_ALIASES).doesNotContain("");
    }

    @Test
    void survivesAnEmptyOrNullDraft() {
        MatchResult result = MatchScorer.score(new MatchDraft(null, null, null, null, null, null), CV);

        assertThat(result.score()).isZero();
        assertThat(result.band()).isEqualTo(Band.WEAK);
        assertThat(result.requirements()).isEmpty();
        assertThat(result.tailoredSummary()).isEmpty();
    }

    @Test
    void scoreBands() {
        assertThat(band(8, 10)).isEqualTo(Band.STRONG);
        assertThat(band(7, 10)).isEqualTo(Band.GOOD);
        assertThat(band(5, 10)).isEqualTo(Band.FAIR);
        assertThat(band(3, 10)).isEqualTo(Band.WEAK);
    }

    @Test
    void breakdownCountsEachImportanceSeparately() {
        List<Requirement> reqs = List.of(
                req(Importance.REQUIRED, Status.MATCH), req(Importance.REQUIRED, Status.PARTIAL),
                req(Importance.PREFERRED, Status.MISSING));

        MatchResult.Breakdown b = MatchScorer.computeScore(reqs).breakdown();

        assertThat(b.required()).isEqualTo(new MatchResult.Tally(2, 1, 1, 0));
        assertThat(b.preferred()).isEqualTo(new MatchResult.Tally(1, 0, 0, 1));
    }

    private static Band band(int matched, int total) {
        List<Requirement> reqs = new java.util.ArrayList<>();
        reqs.addAll(Collections.nCopies(matched, req(Importance.REQUIRED, Status.MATCH)));
        reqs.addAll(Collections.nCopies(total - matched, req(Importance.REQUIRED, Status.MISSING)));
        return MatchScorer.computeScore(reqs).band();
    }

    private static Requirement req(Importance importance, Status status) {
        return new Requirement("x", Category.TOOL, importance, status, "", List.of(), "");
    }

    private static Requirement find(MatchResult result, String name) {
        return result.requirements().stream().filter(r -> r.name().equals(name)).findFirst().orElseThrow();
    }
}
