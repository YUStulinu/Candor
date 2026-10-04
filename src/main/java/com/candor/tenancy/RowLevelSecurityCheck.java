package com.candor.tenancy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * PostgreSQL silently skips row-level security for superusers and BYPASSRLS
 * roles. The application still filters every query by user, but the second
 * layer would be gone — so say so loudly at startup instead of failing open quietly.
 */
@Component
class RowLevelSecurityCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RowLevelSecurityCheck.class);

    private final JdbcClient jdbc;

    RowLevelSecurityCheck(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        Boolean bypasses = jdbc.sql("SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname = current_user")
                .query(Boolean.class)
                .optional()
                .orElse(false);
        if (bypasses) {
            log.warn("The database role used by the application is a superuser or has BYPASSRLS: row-level "
                    + "security is NOT enforced. Use a dedicated, non-superuser role (see README, 'Database roles').");
        } else {
            log.info("Row-level security is enforced for the application's database role.");
        }
    }
}
