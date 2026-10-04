package com.candor.common;

import java.util.Set;

/** Picking a value from a fixed set of choices, safely: input from clients and from the AI may be null or anything. */
public final class Choices {

    private Choices() {
    }

    /**
     * {@code value} if it is one of {@code allowed}, otherwise {@code fallback}.
     * (Null-safe on purpose: {@code Set.of(...).contains(null)} throws.)
     */
    public static String oneOf(String value, Set<String> allowed, String fallback) {
        return value != null && allowed.contains(value) ? value : fallback;
    }
}
