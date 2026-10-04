package com.candor.task;

import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonValue;

public enum AiTaskStatus {
    QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED;
    }

    public static AiTaskStatus fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
