package com.candor.ai;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The system prompts, kept as plain-text resources under {@code prompts/} so
 * they can be read and reviewed without wading through Java. Placeholders are
 * {@code {{name}}}; rendering fails loudly if one is left unfilled.
 *
 * <p>One rule runs through all of them: the model may rephrase and emphasize
 * what is in the CV, but must never invent experience. An application built on
 * invented claims falls apart in the interview.
 */
@Component
public class Prompts {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");

    private static final Map<String, String> LENGTHS = Map.of(
            "short", "about 150-200 words, 3 short paragraphs",
            "standard", "about 250-320 words, 4 paragraphs",
            "long", "about 350-420 words, 4-5 paragraphs");

    private static final Map<String, String> TONES = Map.of(
            "professional", "professional and confident, clear and direct",
            "warm", "warm and personable while staying professional",
            "concise", "crisp and to the point, no pleasantries beyond what is polite",
            "enthusiastic", "energetic and genuinely enthusiastic, without exaggeration");

    private final String extractJob = load("prompts/extract-job.txt");
    private final String analyzeMatch = load("prompts/analyze-match.txt");
    private final String coverLetter = load("prompts/cover-letter.txt");

    public String extractJobSystem() {
        return extractJob;
    }

    public String analyzeMatchSystem(String language) {
        return render(analyzeMatch, Map.of("languageInstruction", languageInstruction(language)));
    }

    public String coverLetterSystem(CoverLetterOptions options) {
        String greeting = options.hiringManager().isEmpty()
                ? "use a neutral greeting appropriate to the language (e.g. \"Dear Hiring Team,\" or \"Bună ziua,\")"
                : "address it to " + options.hiringManager();
        return render(coverLetter, Map.of(
                "length", LENGTHS.getOrDefault(options.length(), LENGTHS.get("standard")),
                "tone", TONES.getOrDefault(options.tone(), TONES.get("professional")),
                "greeting", greeting,
                "languageInstruction", languageInstruction(options.language())));
    }

    static String languageInstruction(String language) {
        return switch (language == null ? "auto" : language) {
            case "en" -> "Write all free-text fields in English.";
            case "ro" -> "Write all free-text fields in Romanian, with correct diacritics (ă, â, î, ș, ț).";
            default -> "Write all free-text fields in the same language as the job advertisement.";
        };
    }

    static String render(String template, Map<String, String> values) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = values.get(m.group(1));
            if (value == null) {
                throw new IllegalStateException("Prompt placeholder {{" + m.group(1) + "}} has no value");
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String load(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException("Missing prompt resource " + path, e);
        }
    }
}
