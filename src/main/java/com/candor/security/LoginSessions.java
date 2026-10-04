package com.candor.security;

import java.util.Map;
import java.util.UUID;

import com.candor.user.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

/** Starting, rotating and revoking login sessions. */
@Component
class LoginSessions {

    private final SecurityContextRepository contextRepository;
    private final CookieCsrfTokenRepository csrfTokens;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    private final SecurityContextHolderStrategy holder = SecurityContextHolder.getContextHolderStrategy();

    LoginSessions(SecurityContextRepository contextRepository, CookieCsrfTokenRepository csrfTokens,
                  FindByIndexNameSessionRepository<? extends Session> sessions) {
        this.contextRepository = contextRepository;
        this.csrfTokens = csrfTokens;
        this.sessions = sessions;
    }

    /**
     * Logs the user in on this request. The session id is always replaced
     * (an id planted before login is worthless afterwards — session fixation),
     * and so is the CSRF token.
     */
    void establish(User user, HttpServletRequest request, HttpServletResponse response) {
        if (request.getSession(false) != null) {
            request.changeSessionId();
        } else {
            request.getSession(true);
        }
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(user.getId(), user.getEmail()), null,
                AuthorityUtils.createAuthorityList("ROLE_USER"));
        SecurityContext context = holder.createEmptyContext();
        context.setAuthentication(authentication);
        holder.setContext(context);
        contextRepository.saveContext(context, request, response);
        rotateCsrfToken(request, response);
    }

    /** Ends every other session of this user, e.g. after a password change. Returns how many. */
    int revokeOtherSessions(UUID userId, HttpServletRequest request) {
        HttpSession current = request.getSession(false);
        String currentId = current == null ? null : current.getId();
        Map<String, ? extends Session> all = sessions.findByPrincipalName(userId.toString());
        int revoked = 0;
        for (String id : all.keySet()) {
            if (!id.equals(currentId)) {
                sessions.deleteById(id);
                revoked++;
            }
        }
        return revoked;
    }

    void rotateSessionId(HttpServletRequest request, HttpServletResponse response) {
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        rotateCsrfToken(request, response);
    }

    void endCurrent(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        holder.clearContext();
    }

    private void rotateCsrfToken(HttpServletRequest request, HttpServletResponse response) {
        csrfTokens.saveToken(csrfTokens.generateToken(request), request, response);
    }
}
