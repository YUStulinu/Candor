package com.candor.job;

import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** The board's columns, in order. */
public enum JobStatus {
    SAVED, APPLIED, INTERVIEW, OFFER, REJECTED;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Still waiting on the employer: these columns get follow-up reminders. */
    public boolean isActive() {
        return this == APPLIED || this == INTERVIEW;
    }

    public static JobStatus fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }

    /** Stored as the same lower-case code the API uses (and the CHECK constraint allows). */
    @Converter(autoApply = true)
    public static class DbConverter implements AttributeConverter<JobStatus, String> {

        @Override
        public String convertToDatabaseColumn(JobStatus status) {
            return status == null ? null : status.code();
        }

        @Override
        public JobStatus convertToEntityAttribute(String code) {
            return code == null ? null : fromCode(code);
        }
    }
}
