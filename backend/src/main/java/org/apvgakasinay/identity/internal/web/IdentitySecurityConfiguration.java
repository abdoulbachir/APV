package org.apvgakasinay.identity.internal.web;

import jakarta.servlet.DispatcherType;
import org.apvgakasinay.audit.AuditService;
import org.apvgakasinay.identity.internal.AccountRepository;
import org.apvgakasinay.identity.internal.IdentityProperties;
import org.apvgakasinay.identity.internal.Sessions;
import org.apvgakasinay.identity.internal.Throttle;
import org.apvgakasinay.identity.internal.IdentityClock;
import org.apvgakasinay.shared.AddressLimiter;
import org.apvgakasinay.shared.ErrorWriter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagerFactories;
import org.springframework.security.authorization.AuthorizationManagerFactory;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.session.web.http.HttpSessionIdResolver;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * The security filter chain. The order of checks of the contract is built from four parts:
 *
 *   BeforeCsrfFilter   steps 1 to 3, and the absolute deadline
 *   CsrfFilter         step 4, Spring Security's own, with the token stored in the session
 *   AfterCsrfFilter    steps 5 and 6
 *   the controller     steps 7 and 8
 *
 * The same four parts serve the operations other modules declare with ApiOperation (giving and
 * donation review): nothing is inserted before or between the steps for them.
 *
 * Spring Security's authorization rules stay in place behind that as a second barrier: deny
 * by default, and its multi-factor support requires both factors for staff (ADR 0002, probe 1).
 */
@Configuration
@EnableWebSecurity
class IdentitySecurityConfiguration {

    /** The one message of every 403 csrf_invalid, whichever part of step 4 gives it. */
    static final String CSRF_REFUSAL = "Missing or invalid CSRF token";

    private static boolean has(Authentication authentication, String authority) {
        return authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream().anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private static boolean isStaff(Authentication authentication) {
        return has(authentication, "ROLE_ADMIN") || has(authentication, "ROLE_SUPER_ADMIN");
    }

    /** One cookie. The secure, host-only form is mandatory outside the dev and test profiles (checked at start-up). */
    @Bean
    CookieSerializer sessionCookie(IdentityProperties properties, IdentityClock clock) {
        DefaultCookieSerializer cookie = new SessionCookie(clock);
        cookie.setCookieName(properties.cookieName());
        cookie.setUseSecureCookie(properties.cookieSecure());
        cookie.setUseHttpOnlyCookie(true);
        cookie.setSameSite("Lax");
        cookie.setCookiePath("/");
        // No Domain, and no Max-Age: a session cookie whose lifetime the server decides. The one
        // exception is a donor's stay-signed-in session (SessionCookie, donor-accounts.md 4).
        return cookie;
    }

    /**
     * The session cookie as I&S 4.2 describes it. A cookie written for the new identifier of a
     * donor's stay-signed-in session carries {@code Max-Age} until that session's absolute deadline,
     * so it survives closing the browser; every other cookie is a session cookie, and the cookie
     * that withdraws a session is unchanged. The server decides expiry in both cases.
     */
    static final class SessionCookie extends DefaultCookieSerializer {

        private final IdentityClock clock;

        SessionCookie(IdentityClock clock) {
            this.clock = clock;
        }

        @Override
        public void writeCookieValue(CookieValue value) {
            String written = value.getCookieValue();
            if (written != null && !written.isEmpty() && value.getRequest() != null
                    && value.getRequest().getAttribute(Sessions.COOKIE_DEADLINE) instanceof Long deadline) {
                value.setCookieMaxAge((int) Math.max(1, Math.min(Integer.MAX_VALUE, deadline - clock.now().getEpochSecond())));
            }
            super.writeCookieValue(value);
        }
    }

    /** The session cookie is read through a resolver that ignores values that are not identifiers. */
    @Bean
    HttpSessionIdResolver sessionIdResolver(CookieSerializer sessionCookie) {
        return new SessionCookieResolver(sessionCookie);
    }

    /**
     * Spring Security's strict firewall, with one allowance: a percent-encoded percent sign in
     * the path. The accepted public behavior is that any malformed case code answers 404
     * case_not_found; refusing that one encoding with a bare 400 would change it. Encoded
     * slashes, path traversal sequences and everything else stay refused.
     *
     * The firewall does not judge the method. Step 1 of the request order does, for every
     * method there is: the application serves GET, HEAD and POST on the paths it declares and
     * answers anything else, TRACE included, 405 method_not_allowed with Allow, or 404.
     */
    @Bean
    HttpFirewall httpFirewall() {
        StrictHttpFirewall firewall = new StrictHttpFirewall();
        firewall.setAllowUrlEncodedPercent(true);
        firewall.setUnsafeAllowAnyHttpMethod(true);
        return firewall;
    }

    /**
     * What the firewall refuses (a path with a semicolon, an encoded slash, a doubled slash, a
     * traversal sequence) is answered in the contract's shape, not with the framework's error body.
     */
    @Bean
    RequestRejectedHandler requestRejectedHandler() {
        return (request, response, rejected) -> ErrorWriter.write(request, response, 400, "validation_error", "Malformed request");
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository() {
        // The token lives in the server-side session. There is no CSRF cookie.
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain apiFilterChain(HttpSecurity http, CsrfTokenRepository csrfTokens, SecurityContextRepository contexts,
                                       ObjectProvider<RequestMappingHandlerMapping> mappings, IdentityProperties properties,
                                       IdentityClock clock, Throttle throttle, AccountRepository accounts, AuditService audit,
                                       ObjectProvider<AddressLimiter> limiters,
                                       org.apvgakasinay.identity.internal.email.EmailSettings email,
                                       org.apvgakasinay.identity.internal.EmailFlows flows) throws Exception {
        AuthorizationManagerFactory<RequestAuthorizationContext> factors = AuthorizationManagerFactories
                .<RequestAuthorizationContext>multiFactor()
                .when(IdentitySecurityConfiguration::isStaff)
                .requireFactors(Sessions.PASSWORD_FACTOR, Sessions.TOTP_FACTOR)
                .build();
        AuthorizationManager<RequestAuthorizationContext> fullySignedIn = factors.authenticated();
        AuthorizationManager<RequestAuthorizationContext> awaitingSecondFactor = (authentication, context) -> {
            Authentication current = authentication.get();
            return new AuthorizationDecision(isStaff(current) && has(current, Sessions.PASSWORD_FACTOR) && !has(current, Sessions.TOTP_FACTOR));
        };

        http
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens).csrfTokenRequestHandler(new CsrfTokenHandler()))
                .securityContext(context -> context.securityContextRepository(contexts))
                .addFilterBefore(new BeforeCsrfFilter(new Routes(mappings), properties, clock, csrfTokens), CsrfFilter.class)
                .addFilterAfter(new AfterCsrfFilter(throttle, accounts, properties, audit, clock, limiters, email, flows), CsrfFilter.class)
                .headers(headers -> headers
                        // Caching is set per path by RequestIdFilter: no-cache for public reads, no-store for identity.
                        .cacheControl(cache -> cache.disable())
                        .referrerPolicy(policy -> policy.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(policy -> policy.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .addHeaderWriter(new StaticHeadersWriter("Cross-Origin-Resource-Policy", "same-origin")))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/site", "/api/stats", "/api/cases", "/api/cases/**", "/api/donors/recent", "/api/team", "/media/public/**").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/api/site", "/api/stats", "/api/cases", "/api/cases/**", "/api/donors/recent", "/api/team", "/media/public/**").permitAll()
                        .requestMatchers("/api/auth/csrf", "/api/auth/options", "/api/auth/register", "/api/auth/login",
                                "/api/auth/logout", "/api/auth/set-password").permitAll()
                        // Email (contract/email.md): the emailed links work in any session state; the token is the proof.
                        .requestMatchers("/api/auth/verify-email", "/api/auth/verify-email/check", "/api/auth/verify-email/resend", "/api/auth/password-reset",
                                "/api/auth/email-change/confirm", "/api/email/opt-out").permitAll()
                        .requestMatchers("/api/auth/mfa/verify", "/api/auth/mfa/enroll", "/api/auth/mfa/confirm").access(awaitingSecondFactor)
                        .requestMatchers("/api/me", "/api/auth/change-password", "/api/auth/mfa/recovery-codes").access(fullySignedIn)
                        // The signed-in person's own data (contract/donor-accounts.md): gifts, claims, deletion, picture.
                        .requestMatchers("/api/me/**").access(fullySignedIn)
                        // Giving is open to every session state (contract/donation-lifecycle.md, 11.1); review is staff only.
                        .requestMatchers(HttpMethod.GET, "/api/giving/methods").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/api/giving/methods").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/donations", "/api/donations/evidence", "/api/donations/status").permitAll()
                        .requestMatchers("/api/admin/donations", "/api/admin/donations/**").access(fullySignedIn)
                        // The team of the About page: read by anyone, managed by staff only (contract/team-members.md, 7.1).
                        .requestMatchers("/api/admin/team/**").access(fullySignedIn)
                        // Case administration: staff only (contract/case-administration.md 13); the permission is the operation's.
                        .requestMatchers("/api/admin/cases", "/api/admin/cases/**", "/api/admin/featured", "/api/admin/fund").access(fullySignedIn)
                        // Contract 0.10.0, money out: disbursements, their proofs and corrections, transfers (money-out.md 11).
                        .requestMatchers("/api/admin/disbursements/**", "/api/admin/transfers", "/api/admin/transfers/**").access(fullySignedIn)
                        // Contract 0.11.0, currencies (currencies.md 3): the rates read by anyone, set by staff only; the permission is the operation's.
                        .requestMatchers(HttpMethod.GET, "/api/currencies").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/api/currencies").permitAll()
                        .requestMatchers("/api/admin/exchange-rates/**").access(fullySignedIn)
                        // Contract 0.12.0, super administration (super-administration.md 6): payment methods and staff, the
                        // super administrator's; the permission is the operation's.
                        .requestMatchers("/api/admin/payment-methods", "/api/admin/payment-methods/**", "/api/admin/payment-method-order",
                                "/api/admin/staff", "/api/admin/staff/**").access(fullySignedIn)
                        // Contract 0.13.0, site administration (site-administration.md 8): categories, the audit log and the
                        // contact messages, the super administrator's; the permission is the operation's.
                        .requestMatchers("/api/admin/categories", "/api/admin/categories/**", "/api/admin/category-order", "/api/admin/audit/**",
                                "/api/admin/contact-messages", "/api/admin/contact-messages/**").access(fullySignedIn)
                        // The contact form is open to every session state (site-administration.md 4.1).
                        .requestMatchers(HttpMethod.POST, "/api/contact").permitAll()
                        // Deny by default: a path with no rule above is refused.
                        .anyRequest().denyAll())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .requestCache(cache -> cache.disable())
                .exceptionHandling(errors -> errors
                        // Never a redirect, never HTML.
                        .authenticationEntryPoint((request, response, failure) ->
                                ErrorWriter.write(request, response, 401, "unauthenticated", "Sign-in required"))
                        .accessDeniedHandler((request, response, denied) -> {
                            if (denied instanceof CsrfException) {
                                ErrorWriter.write(request, response, 403, "csrf_invalid", CSRF_REFUSAL);
                            } else {
                                ErrorWriter.write(request, response, 403, "forbidden", "Not allowed");
                            }
                        }));
        return http.build();
    }
}
