package com.candor.matching;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalization and matching that survive the ways one word gets written:
 * diacritics (experiență = experienta), case, unicode dashes, and technical
 * names with punctuation (C++, C#, Node.js, .NET, CI/CD).
 */
public final class TextMatching {

    private static final Pattern COMBINING_MARKS = Pattern.compile("[\\u0300-\\u036f]");
    private static final Pattern UNICODE_DASHES = Pattern.compile("[\\u2010-\\u2015]");
    private static final Pattern CURLY_APOSTROPHES = Pattern.compile("[\\u2018\\u2019]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern TOKEN_SEPARATORS = Pattern.compile("[^a-z0-9+#.]+");
    private static final Pattern NUMBER = Pattern.compile("(?<![a-z0-9])\\d+(?:[.,]\\d+)?(?![a-z0-9])");

    private TextMatching() {
    }

    /** Lower-case, diacritics stripped, dashes and quotes unified, whitespace collapsed. */
    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String s = Normalizer.normalize(text, Normalizer.Form.NFD);
        s = COMBINING_MARKS.matcher(s).replaceAll("");
        s = s.toLowerCase(java.util.Locale.ROOT);
        s = UNICODE_DASHES.matcher(s).replaceAll("-");
        s = CURLY_APOSTROPHES.matcher(s).replaceAll("'");
        s = WHITESPACE.matcher(s).replaceAll(" ");
        return s.strip();
    }

    /**
     * True when {@code term} occurs in the already-normalized text as a whole term.
     * A word boundary is only required on a side where the term starts or ends
     * with a letter or digit, so "C++" and ".NET" match inside "ASP.NET" while
     * "Java" does not match inside "JavaScript". Single characters ("R", "C")
     * are too ambiguous to check literally and never match.
     */
    public static boolean containsTerm(String normalizedText, String term) {
        String t = normalize(term);
        if (t.length() < 2) {
            return false;
        }
        boolean boundaryBefore = isAlphanumeric(t.charAt(0));
        boolean boundaryAfter = isAlphanumeric(t.charAt(t.length() - 1));
        int from = 0;
        while (true) {
            int start = normalizedText.indexOf(t, from);
            if (start < 0) {
                return false;
            }
            int end = start + t.length();
            boolean startOk = !boundaryBefore || start == 0 || !isAlphanumeric(normalizedText.charAt(start - 1));
            boolean endOk = !boundaryAfter || end == normalizedText.length() || !isAlphanumeric(normalizedText.charAt(end));
            if (startOk && endOk) {
                return true;
            }
            from = start + 1;
        }
    }

    /** The meaningful words of a text: normalized, split on punctuation, at least 3 characters. */
    public static List<String> tokens(String text) {
        return Arrays.stream(TOKEN_SEPARATORS.split(normalize(text)))
                .filter(w -> w.length() >= 3)
                .toList();
    }

    /**
     * True when a quoted snippet really comes from the text: an exact (normalized)
     * substring, or at least 80% of its meaningful words present. The fuzzy path
     * tolerates line breaks and small differences inside a quote, without letting
     * invented evidence through.
     */
    public static boolean snippetAppearsIn(String normalizedText, String snippet) {
        String n = normalize(snippet);
        if (n.length() >= 4 && normalizedText.contains(n)) {
            return true;
        }
        List<String> words = tokens(snippet);
        if (words.size() < 2) {
            return false;
        }
        long hits = words.stream().filter(normalizedText::contains).count();
        return (double) hits / words.size() >= 0.8;
    }

    /**
     * Numbers in {@code text} that never appear in {@code source}: a cheap guard
     * against invented figures ("4+ years", "saved 30%") in generated text.
     * Digits inside words (the 2 in "B2", the 3 in "Web3") are ignored, and
     * "2.5" and "2,5" count as the same number.
     */
    public static List<String> numbersNotIn(String text, String source) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = NUMBER.matcher(normalize(text));
        while (m.find()) {
            found.add(m.group());
        }
        String normalizedSource = normalize(source);
        List<String> missing = new ArrayList<>();
        for (String number : found) {
            String pattern = "(?<![0-9])" + number.replaceAll("[.,]", "[.,]") + "(?![0-9])";
            if (!Pattern.compile(pattern).matcher(normalizedSource).find()) {
                missing.add(number);
            }
        }
        return missing;
    }

    private static boolean isAlphanumeric(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
    }
}
