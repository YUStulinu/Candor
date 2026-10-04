package com.candor.support;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The PostgreSQL the integration tests run against.
 *
 * <p>Normally a throwaway container (Testcontainers, the same major version as
 * production), started once and shared by every test class. Without Docker,
 * an existing database can be named with CANDOR_TEST_DB_URL (plus
 * CANDOR_TEST_DB_OWNER / _OWNER_PASSWORD for migrations); it needs a
 * non-superuser role candor_app/candor_app, created as in
 * src/test/resources/db/test-roles.sql. With neither, the tests are skipped.
 *
 * <p>Two roles, like production: migrations run as the owner, the application
 * as candor_app — so row-level security is really enforced during the tests.
 */
public final class TestDatabase {

    public static final String APP_USER = "candor_app";
    public static final String APP_PASSWORD = "candor_app";

    private static final String URL;
    private static final String OWNER;
    private static final String OWNER_PASSWORD;

    static {
        String external = System.getenv("CANDOR_TEST_DB_URL");
        if (external != null && !external.isBlank()) {
            URL = external;
            OWNER = env("CANDOR_TEST_DB_OWNER", "candor_owner");
            OWNER_PASSWORD = env("CANDOR_TEST_DB_OWNER_PASSWORD", "candor_owner");
        } else if (dockerAvailable()) {
            @SuppressWarnings("resource") // lives for the whole test run
            PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine")
                    .withInitScript("db/test-roles.sql");
            postgres.start(); // stopped by Testcontainers' reaper when the JVM exits
            URL = postgres.getJdbcUrl();
            OWNER = postgres.getUsername();
            OWNER_PASSWORD = postgres.getPassword();
        } else {
            URL = null;
            OWNER = null;
            OWNER_PASSWORD = null;
        }
    }

    private TestDatabase() {
    }

    /** Used by {@code @EnabledIf} on the integration tests. */
    public static boolean available() {
        return URL != null;
    }

    public static String url() {
        return URL;
    }

    public static String owner() {
        return OWNER;
    }

    public static String ownerPassword() {
        return OWNER_PASSWORD;
    }

    private static boolean dockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
