package com.candor.security;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.candor.common.ApiException;
import com.candor.common.Ids;
import com.candor.config.CandorProperties;
import com.candor.user.User;
import com.candor.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registration, login and account management.
 *
 * <p>Login is written to leak as little as possible: a wrong password, an
 * unknown email and a locked account all produce the same answer, and an
 * unknown email still costs one Argon2 verification, so response times don't
 * reveal which emails have accounts. Password verification runs outside any
 * database transaction — it is deliberately slow and must not hold a connection.
 */
@Service
public class AuthService {

    static final String INVALID_LOGIN =
            "Email or password is incorrect. After several failed attempts the account is locked for a few minutes.";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final CandorProperties.Security settings;
    private final Clock clock;
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, CandorProperties properties,
                       Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.settings = properties.security();
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("timing-equalizer-" + UUID.randomUUID());
    }

    @Transactional
    public User register(String email, String password, String displayName) {
        String normalized = normalizeEmail(email);
        PasswordPolicy.check(password, normalized);
        if (users.existsByEmail(normalized)) {
            throw ApiException.conflict("email_taken", "An account with this email already exists. Log in instead.");
        }
        User user = new User(Ids.newId(), normalized, passwordEncoder.encode(password), displayName.strip(),
                clock.instant());
        return users.saveAndFlush(user);
    }

    public User authenticate(String email, String password) {
        Optional<User> found = users.findByEmail(normalizeEmail(email));
        Instant now = clock.instant();

        if (found.isEmpty() || found.get().isLocked(now)) {
            passwordEncoder.matches(password, dummyHash);
            throw invalidLogin();
        }
        User user = found.get();
        if (user.getLockedUntil() != null) {
            users.resetFailedLogins(user.getId()); // the lock has expired: start counting afresh
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            users.recordFailedLogin(user.getId(), settings.maxFailedLogins(), now.plus(settings.lockoutDuration()));
            throw invalidLogin();
        }
        if (user.getFailedLoginAttempts() > 0) {
            users.resetFailedLogins(user.getId());
        }
        if (passwordEncoder.upgradeEncoding(user.getPasswordHash())) {
            // Hashing parameters were raised since this hash was made: re-hash while we have the password.
            users.updatePasswordHash(user.getId(), passwordEncoder.encode(password));
        }
        return user;
    }

    public User currentUser(UUID userId) {
        return users.findById(userId).orElseThrow(() ->
                new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "Please log in to continue."));
    }

    @Transactional
    public User rename(UUID userId, String displayName) {
        User user = currentUser(userId);
        user.rename(displayName.strip(), clock.instant());
        return user;
    }

    public void changePassword(UUID userId, String currentPassword, String newPassword) {
        User user = currentUser(userId);
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw ApiException.badRequest("wrong_password", "Your current password is not correct.");
        }
        if (currentPassword.equals(newPassword)) {
            throw ApiException.badRequest("same_password", "The new password must be different from the current one.");
        }
        PasswordPolicy.check(newPassword, user.getEmail());
        users.updatePasswordHash(userId, passwordEncoder.encode(newPassword));
    }

    /** Deletes the account and, through ON DELETE CASCADE, every job, CV, letter and task it owns. */
    public void deleteAccount(UUID userId, String password) {
        User user = currentUser(userId);
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw ApiException.badRequest("wrong_password", "Your password is not correct.");
        }
        users.deleteById(userId);
    }

    static String normalizeEmail(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    private static ApiException invalidLogin() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", INVALID_LOGIN);
    }
}
