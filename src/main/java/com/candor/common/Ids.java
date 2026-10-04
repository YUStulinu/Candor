package com.candor.common;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * UUID version 7 (RFC 9562): 48 bits of Unix milliseconds, then random bits.
 * New ids sort by creation time, so inserts land at the end of the primary-key
 * B-tree instead of at random pages (as with v4), while staying unguessable.
 * Ids are generated in the application, so an entity has its id before it is saved.
 */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {
    }

    public static UUID newId() {
        long millis = System.currentTimeMillis();
        long randA = RANDOM.nextLong();
        long randB = RANDOM.nextLong();

        long msb = (millis << 16) | 0x7000L | (randA & 0x0FFFL);             // timestamp | version 7 | rand_a
        long lsb = (randB & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;      // variant 10 | rand_b
        return new UUID(msb, lsb);
    }
}
