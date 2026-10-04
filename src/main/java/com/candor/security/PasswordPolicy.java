package com.candor.security;

import java.util.Locale;
import java.util.Set;

import com.candor.common.ApiException;

/**
 * Length matters far more than character classes (NIST SP 800-63B): at least
 * 10 characters, no composition rules, a check against the most common
 * passwords and against the email itself. The upper bound keeps a single
 * login request from costing an unbounded amount of hashing work.
 */
final class PasswordPolicy {

    static final int MIN_LENGTH = 10;
    static final int MAX_LENGTH = 128;

    private static final Set<String> COMMON = Set.of(
            "1234567890", "12345678910", "0123456789", "1q2w3e4r5t", "qwertyuiop", "password12", "password123",
            "passw0rd123", "iloveyou12", "abcdefghij", "qwerty1234", "1111111111", "0000000000", "letmein123",
            "welcome123", "admin12345", "parola1234", "parolamea1", "qazwsxedcr", "zxcvbnm123");

    private PasswordPolicy() {
    }

    static void check(String password, String email) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw ApiException.badRequest("weak_password",
                    "Use a password of at least " + MIN_LENGTH + " characters. A short sentence works well.");
        }
        if (password.length() > MAX_LENGTH) {
            throw ApiException.badRequest("weak_password", "Use a password of at most " + MAX_LENGTH + " characters.");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON.contains(lower) || password.chars().distinct().count() < 4) {
            throw ApiException.badRequest("weak_password", "That password is too easy to guess. Pick a less common one.");
        }
        if (email != null && !email.isBlank()) {
            String localPart = email.substring(0, Math.max(0, email.indexOf('@')));
            if (lower.equals(email) || (localPart.length() >= 4 && lower.contains(localPart))) {
                throw ApiException.badRequest("weak_password", "Don't use your email address in your password.");
            }
        }
    }
}
