package com.candor.tenancy;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.session.jdbc.config.annotation.SpringSessionTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Two transaction managers, each with one job.
 *
 * <ul>
 *   <li>The primary one is tenant-aware: every {@code @Transactional} method and
 *       every Spring Data repository call runs through it, so row-level security
 *       always knows whose transaction it is.</li>
 *   <li>Spring Session gets a plain JDBC one. Session tables hold no user data, and
 *       they <em>must not</em> go through the tenant-aware manager: finding out who
 *       the user is means loading the session, and loading the session through a
 *       manager that first asks who the user is would recurse.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class PersistenceConfig {

    @Bean
    @Primary
    PlatformTransactionManager transactionManager(EntityManagerFactory emf) {
        return new TenantAwareJpaTransactionManager(emf);
    }

    @Bean
    @SpringSessionTransactionManager
    PlatformTransactionManager sessionTransactionManager(DataSource dataSource) {
        return new JdbcTransactionManager(dataSource);
    }
}
