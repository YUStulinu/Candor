package com.candor.security;

import java.io.Serial;
import java.io.Serializable;
import java.util.UUID;

import com.candor.tenancy.TenantPrincipal;
import org.springframework.security.core.AuthenticatedPrincipal;

/**
 * The logged-in user as stored in the HTTP session. Deliberately small (no
 * password hash, nothing that changes often), because Spring Session
 * serializes it into the spring_session_attributes table on every change.
 *
 * <p>{@link #getName()} is the user id: Spring Session indexes sessions by it,
 * which is how "log out my other devices" finds them.
 */
public record AuthenticatedUser(UUID id, String email) implements TenantPrincipal, AuthenticatedPrincipal, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    public UUID userId() {
        return id;
    }

    @Override
    public String getName() {
        return id.toString();
    }
}
