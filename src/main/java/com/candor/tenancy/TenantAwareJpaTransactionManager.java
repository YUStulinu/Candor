package com.candor.tenancy;

import java.sql.PreparedStatement;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.Session;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A JPA transaction manager that tells PostgreSQL whose transaction this is.
 *
 * <p>Right after a transaction begins, it runs
 * {@code set_config('app.user_id', ..., true)} and {@code set_config('app.system', ..., true)}
 * on the transaction's connection. The {@code true} makes both settings local
 * to the transaction: they vanish at commit or rollback, so a pooled
 * connection can never carry one user's identity into another user's request.
 * The row-level security policies (V5 migration) read these settings.
 *
 * <p>JDBC access through JdbcClient in the same transaction shares the
 * connection, so it is covered too.
 */
public class TenantAwareJpaTransactionManager extends JpaTransactionManager {

    private static final String SET_SCOPE_SQL =
            "SELECT set_config('app.user_id', ?, true), set_config('app.system', ?, true)";

    private static final org.slf4j.Logger scopeLog = org.slf4j.LoggerFactory.getLogger(TenantAwareJpaTransactionManager.class);

    public TenantAwareJpaTransactionManager(EntityManagerFactory emf) {
        super(emf);
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        super.doBegin(transaction, definition);

        EntityManagerHolder holder =
                (EntityManagerHolder) TransactionSynchronizationManager.getResource(obtainEntityManagerFactory());
        if (holder == null) {
            throw new IllegalStateException("No EntityManager bound to the new transaction");
        }
        EntityManager em = holder.getEntityManager();

        TenantContext.Scope scope = TenantContext.current();
        String userId = scope instanceof TenantContext.UserScope(var id) ? id.toString() : "";
        String system = scope instanceof TenantContext.SystemScope ? "on" : "off";
        if (scopeLog.isTraceEnabled()) {
            scopeLog.trace("Transaction {} begins with scope {}", definition.getName(), scope);
        }

        em.unwrap(Session.class).doWork(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(SET_SCOPE_SQL)) {
                ps.setString(1, userId);
                ps.setString(2, system);
                ps.execute();
            }
        });
    }
}
