package com.candor.tenancy;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Whose data the current thread may touch — the input to PostgreSQL row-level
 * security. Web requests get it from the logged-in user automatically.
 * Background work must state it explicitly, either as one user
 * ({@link #callAs}) or, for cross-user maintenance, as the system ({@link #callAsSystem}).
 *
 * <p>The scope has to be set <em>before</em> a transaction starts, because the
 * transaction manager copies it into the database session at transaction begin.
 */
public final class TenantContext {

    public sealed interface Scope permits UserScope, SystemScope, NoScope {
    }

    public record UserScope(UUID userId) implements Scope {
    }

    public record SystemScope() implements Scope {
    }

    public record NoScope() implements Scope {
    }

    private static final Scope SYSTEM = new SystemScope();
    private static final Scope NONE = new NoScope();
    private static final ThreadLocal<Scope> OVERRIDE = new ThreadLocal<>();

    private TenantContext() {
    }

    public static Scope current() {
        Scope explicit = OVERRIDE.get();
        if (explicit != null) {
            return explicit;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof TenantPrincipal principal) {
            return new UserScope(principal.userId());
        }
        return NONE;
    }

    public static Optional<UUID> currentUserId() {
        return current() instanceof UserScope(UUID id) ? Optional.of(id) : Optional.empty();
    }

    public static <T> T callAs(UUID userId, Supplier<T> work) {
        return callWith(new UserScope(userId), work);
    }

    public static void runAs(UUID userId, Runnable work) {
        callWith(new UserScope(userId), () -> {
            work.run();
            return null;
        });
    }

    public static <T> T callAsSystem(Supplier<T> work) {
        return callWith(SYSTEM, work);
    }

    private static <T> T callWith(Scope scope, Supplier<T> work) {
        Scope previous = OVERRIDE.get();
        OVERRIDE.set(scope);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                OVERRIDE.remove();
            } else {
                OVERRIDE.set(previous);
            }
        }
    }
}
