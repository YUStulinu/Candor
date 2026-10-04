package com.candor.security;

import java.time.Instant;
import java.util.UUID;

import com.candor.ratelimit.RateLimited;
import com.candor.ratelimit.RateLimited.LimitKind;
import com.candor.user.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Account endpoints. Logging out is handled by Spring Security's logout filter
 * at {@code POST /api/auth/logout}.
 */
@RestController
@RequestMapping("/api/auth")
class AuthController {

    private final AuthService auth;
    private final LoginSessions sessions;

    AuthController(AuthService auth, LoginSessions sessions) {
        this.auth = auth;
        this.sessions = sessions;
    }

    record RegisterRequest(
            @NotBlank(message = "Enter your email address.")
            @Email(message = "Enter a valid email address.")
            @Size(max = 254, message = "That email address is too long.") String email,
            @NotBlank(message = "Choose a password.") String password,
            @NotBlank(message = "Tell us what to call you.")
            @Size(max = 80, message = "Your name can be at most 80 characters.") String displayName) {
    }

    record LoginRequest(
            @NotBlank(message = "Enter your email address.") String email,
            @NotBlank(message = "Enter your password.") @Size(max = 256) String password) {
    }

    record RenameRequest(
            @NotBlank(message = "Tell us what to call you.")
            @Size(max = 80, message = "Your name can be at most 80 characters.") String displayName) {
    }

    record ChangePasswordRequest(
            @NotBlank(message = "Enter your current password.") @Size(max = 256) String currentPassword,
            @NotBlank(message = "Choose a new password.") String newPassword) {
    }

    record DeleteAccountRequest(@NotBlank(message = "Enter your password to confirm.") @Size(max = 256) String password) {
    }

    record UserView(UUID id, String email, String displayName, Instant createdAt) {

        static UserView of(User user) {
            return new UserView(user.getId(), user.getEmail(), user.getDisplayName(), user.getCreatedAt());
        }
    }

    /** Makes sure the XSRF-TOKEN cookie is set; the page calls it once on startup. */
    @GetMapping("/csrf")
    ResponseEntity<Void> csrf(CsrfToken token) {
        token.getToken();
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/register")
    @RateLimited(LimitKind.AUTH)
    ResponseEntity<UserView> register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request,
                                      HttpServletResponse response) {
        User user = auth.register(body.email(), body.password(), body.displayName());
        sessions.establish(user, request, response);
        return ResponseEntity.status(HttpStatus.CREATED).body(UserView.of(user));
    }

    @PostMapping("/login")
    @RateLimited(LimitKind.AUTH)
    UserView login(@Valid @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        User user = auth.authenticate(body.email(), body.password());
        sessions.establish(user, request, response);
        return UserView.of(user);
    }

    @GetMapping("/me")
    UserView me(@AuthenticationPrincipal AuthenticatedUser principal) {
        return UserView.of(auth.currentUser(principal.id()));
    }

    @PatchMapping("/me")
    UserView rename(@AuthenticationPrincipal AuthenticatedUser principal, @Valid @RequestBody RenameRequest body) {
        return UserView.of(auth.rename(principal.id(), body.displayName()));
    }

    /** Changes the password and signs out every other device. */
    @PostMapping("/password")
    @RateLimited(LimitKind.AUTH)
    ResponseEntity<Void> changePassword(@AuthenticationPrincipal AuthenticatedUser principal,
                                        @Valid @RequestBody ChangePasswordRequest body,
                                        HttpServletRequest request, HttpServletResponse response) {
        auth.changePassword(principal.id(), body.currentPassword(), body.newPassword());
        sessions.revokeOtherSessions(principal.id(), request);
        sessions.rotateSessionId(request, response);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/delete-account")
    @RateLimited(LimitKind.AUTH)
    ResponseEntity<Void> deleteAccount(@AuthenticationPrincipal AuthenticatedUser principal,
                                       @Valid @RequestBody DeleteAccountRequest body, HttpServletRequest request) {
        auth.deleteAccount(principal.id(), body.password());
        sessions.revokeOtherSessions(principal.id(), request);
        sessions.endCurrent(request);
        return ResponseEntity.noContent().build();
    }
}
