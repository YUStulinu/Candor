package com.candor.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Content fingerprints, used to tell when a CV or a job ad changed after an analysis. */
public final class Hashing {

    private Hashing() {
    }

    public static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java runtime", e);
        }
    }

    /**
     * The 32-bit djb2 hash, in base 36, that the original single-user JobTrail
     * stored with each analysis. Only used when importing an old backup, to
     * check whether an imported analysis still matches its CV and job ad.
     */
    public static String legacyDjb2Base36(String text) {
        int h = 5381;
        String s = text == null ? "" : text;
        for (int i = 0; i < s.length(); i++) {
            h = (h << 5) + h + s.charAt(i);
        }
        return Long.toString(Integer.toUnsignedLong(h), 36);
    }
}
