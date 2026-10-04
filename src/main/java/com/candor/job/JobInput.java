package com.candor.job;

import java.util.UUID;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The editable fields of a job, for both creating (missing = empty) and
 * patching (missing = unchanged). Dates are "YYYY-MM-DD", or "" to clear them.
 */
public record JobInput(
        @Size(max = 120, message = "The company name can be at most 120 characters.") String company,
        @Size(max = 160, message = "The role can be at most 160 characters.") String role,
        @Size(max = 120, message = "The location can be at most 120 characters.") String location,
        @Pattern(regexp = "|remote|hybrid|onsite", message = "Work mode must be remote, hybrid or onsite.")
        String workMode,
        @Size(max = 80, message = "The salary can be at most 80 characters.") String salary,
        @Pattern(regexp = "|intern|junior|mid|senior|lead", message = "Unknown seniority level.") String seniority,
        // Only web links: a "javascript:" URL here would run code when the user clicks "Open".
        @Size(max = 1000, message = "The link can be at most 1000 characters.")
        @Pattern(regexp = "|https?://\\S+", message = "The link must start with http:// or https://.") String link,
        @Size(max = 200, message = "The contact can be at most 200 characters.") String contact,
        @Size(max = 20_000, message = "Notes can be at most 20,000 characters.") String notes,
        @Size(max = 40_000, message = "The job ad can be at most 40,000 characters.") String description,
        @Pattern(regexp = "|[a-z]{2}", message = "Language must be a two-letter code such as en or ro.") String language,
        JobStatus status,
        @Pattern(regexp = "|\\d{4}-\\d{2}-\\d{2}", message = "Dates must look like 2026-10-04.") String appliedOn,
        @Pattern(regexp = "|\\d{4}-\\d{2}-\\d{2}", message = "Dates must look like 2026-10-04.") String followUpOn,
        UUID cvId) {
}
