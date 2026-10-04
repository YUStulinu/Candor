package com.candor.security;

import java.util.Map;

import com.candor.config.CandorProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import tools.jackson.databind.json.JsonMapper;

/**
 * Session-cookie authentication for a single-page app on the same origin.
 *
 * <ul>
 *   <li>Sessions live in PostgreSQL (Spring Session JDBC): any instance can serve
 *       any user, and sessions survive restarts and deploys.</li>
 *   <li>CSRF: the server sets a readable XSRF-TOKEN cookie; the page echoes it in
 *       an X-XSRF-TOKEN header on every state-changing request. Another site can
 *       make the browser send the session cookie, but cannot read this one.</li>
 *   <li>Passwords: Argon2id, behind a DelegatingPasswordEncoder so the stored hash
 *       says which algorithm and parameters made it, and can be upgraded on login.</li>
 *   <li>Unauthenticated API calls get a 401 problem response, never a redirect.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    static final String CSP = String.join("; ",
            "default-src 'self'",
            "script-src 'self'",
            "style-src 'self' https://fonts.googleapis.com",
            "font-src https://fonts.gstatic.com",
            "img-src 'self' data:",
            "connect-src 'self'",
            "object-src 'none'",
            "base-uri 'self'",
            "form-action 'self'",
            "frame-ancestors 'none'");

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, CookieCsrfTokenRepository csrfTokenRepository,
                                            SecurityContextRepository securityContextRepository,
                                            JsonMapper jsonMapper) throws Exception {
        ProblemResponseWriter problems = new ProblemResponseWriter(jsonMapper);

        // Plain (non-XOR) handler: the SPA sends back the raw cookie value in the header.
        // A null attribute name loads the token on every request, so the very first
        // response the page receives already sets the XSRF-TOKEN cookie.
        CsrfTokenRequestAttributeHandler csrfHandler = new CsrfTokenRequestAttributeHandler();
        csrfHandler.setCsrfRequestAttributeName(null);

        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/register", "/api/auth/login", "/api/auth/csrf").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        // Actuator runs on the separate management port (8081), which is not published publicly.
                        .anyRequest().permitAll())
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(csrfHandler))
                .securityContext(context -> context.securityContextRepository(securityContextRepository))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(problems.unauthenticated())
                        .accessDeniedHandler(problems.accessDenied()))
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .requestCache(cache -> cache.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CSP))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.SAME_ORIGIN))
                        .frameOptions(frame -> frame.deny())
                        .contentTypeOptions(Customizer.withDefaults()));
        return http.build();
    }

    @Bean
    CookieCsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieCustomizer(cookie -> cookie.sameSite("Lax").path("/"));
        return repository;
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    PasswordEncoder passwordEncoder(CandorProperties properties) {
        CandorProperties.Security.Argon2 a = properties.security().argon2();
        Argon2PasswordEncoder argon2 = new Argon2PasswordEncoder(
                a.saltLength(), a.hashLength(), a.parallelism(), a.memoryKib(), a.iterations());
        return new DelegatingPasswordEncoder("argon2", Map.of("argon2", argon2));
    }
}
