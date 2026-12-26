/*
 * update: This file assembles the security checks that run before Spring MVC.
 * Read it from top to bottom as three decisions about one browser session.
 * First, choose the cookie settings that Tomcat will use to identify the browser.
 * Next, install the host, request origin, lifetime and traffic checks.
 * Finally, allow a small list of reads and let Spring handle protected logout.
 * An ordinary visit to the preview does not need a session or a login.
 * BrowserSessionTest exercises the chain. Playwright checks the actual HTTP cookie.
 */
package org.madethis.platform.config; // Classes in this package share package-private helpers.

import java.time.Clock; // Reads the time. Tests can supply a fixed clock instead.
import java.time.Duration; // Carries a time value together with its unit.
import java.util.Set; // A set lists distinct permitted tracking mechanisms.

import org.springframework.boot.web.server.Cookie; // Boot's cookie settings, including SameSite.
import org.springframework.boot.web.server.WebServerFactoryCustomizer; // Configures the embedded server.
import org.springframework.boot.web.server.servlet.ConfigurableServletWebServerFactory; // Server setup API.
import org.springframework.boot.web.server.servlet.Session; // Configuration for all sessions, not one user's data.
import org.springframework.context.annotation.Bean; // Makes the object returned by a method injectable.
import org.springframework.context.annotation.Configuration; // Marks a class containing bean factories.
import org.springframework.core.env.Environment; // Provides the validated local or production mode.
import org.springframework.http.HttpHeaders; // Standard HTTP header names.
import org.springframework.http.HttpMethod; // Named request verbs such as GET.
import org.springframework.http.ResponseCookie; // Builds a Set-Cookie response header.
import org.springframework.security.authorization.AuthorizationDecision; // Wraps an allow or deny result.
import org.springframework.security.config.annotation.web.builders.HttpSecurity; // Builds the ordered filter chain.
import org.springframework.security.web.SecurityFilterChain; // Runs security before a controller is selected.
import org.springframework.security.web.context.SecurityContextHolderFilter; // Loads a saved identity for a request.

/** Register shared objects without calling one bean factory from another. */
@Configuration(proxyBeanMethods = false) // Ask Spring to discover the three @Bean methods below.
class HttpSecurityConfiguration { // No public modifier means only this package can name this class directly.

    /** Tomcat keeps session state on this server. A browser gets only a random session identifier. */
    @Bean // Create one reusable session policy during startup.
    Session browserSession(Environment settings) { // The method returns settings. It does not open a user session.
        boolean local = "local".equals(settings.getRequiredProperty("APP_ENV")); // Only local HTTP gets the exception.
        var session = new Session(); // var lets the compiler infer Session from the expression on the right.
        session.setTimeout(Duration.ofMinutes(30)); // Tomcat expires idle sessions even if nobody logs out.
        session.setTrackingModes(Set.of(Session.SessionTrackingMode.COOKIE)); // Never add the ID to a URL.

        // An omitted Domain attribute confines the cookie to the issuing host.
        var cookie = session.getCookie(); // We are editing settings before the server starts.
        cookie.setName(local ? "platform-local" : "__Host-session"); // condition ? valueIfTrue : valueIfFalse
        cookie.setPath("/"); // All routes on this host share the session. Required for the __Host- prefix.
        cookie.setSecure(!local); // ! reverses a boolean. Deployed cookies travel only over HTTPS.
        cookie.setHttpOnly(true); // Page scripts cannot read the browser's session identifier.
        cookie.setSameSite(Cookie.SameSite.LAX); // Allow a top-level GET back from a sign-in provider.
        return session; // Spring passes this configured object to the next two beans.
    }

    /** The type inside angle brackets tells Boot which kind of server this callback can configure. */
    @Bean // Make the callback available to Spring Boot.
    // The server factory type selects an embedded servlet server.
    WebServerFactoryCustomizer<ConfigurableServletWebServerFactory> configureServer(Session session) {
        return factory -> factory.setSession(session); // A lambda is a function Boot calls before starting Tomcat.
    }

    /** Each chained .method(...) adds a rule to the same builder. build() creates the runnable chain. */
    @Bean // Spring Security locates this chain by its return type.
    // The dependencies inside the parentheses are provided by the application context.
    SecurityFilterChain application(HttpSecurity http, PublicIdentity identity, Environment settings,
                                    Session session, org.madethis.platform.auth.AccountSessions accounts) throws Exception {
        boolean local = "local".equals(settings.getRequiredProperty("APP_ENV")); // Use the same mode as Tomcat.
        var guard = new BrowserSessionFilter(identity.baseDomain(), local, Clock.systemUTC()); // One per chain.
        var cookie = session.getCookie(); // Reuse the exact name and flags when clearing a cookie.

        return http // The next calls describe one chain, returned only after build() finishes.
                .addFilterBefore(guard, SecurityContextHolderFilter.class) // Check the host before reading identity.
                .requestCache(cache -> cache.disable()) // Never remember an arbitrary URL as a future redirect.
                // Two nested lambdas tell Spring to change the session ID after successful authentication.
                .sessionManagement(policy -> policy.sessionFixation(fixation -> fixation.changeSessionId()))
                // Login must rotate the ID. Spring's default session-backed CSRF protection remains enabled.
                .logout(logout -> logout.logoutUrl(BrowserSessionController.LOGOUT) // With CSRF, only POST signs out.
                        .addLogoutHandler((request, response, auth) -> accounts.close(auth)) // Revoke this grant too.
                        // This callback controls the response once Spring has cleared the server session.
                        .logoutSuccessHandler((request, response, authentication) -> {
                            // Spring has invalidated the session. Tell the browser to discard its cookie too.
                            var expired = ResponseCookie.from(cookie.getName(), "") // Blank value replaces the old ID.
                                    .path("/").httpOnly(true).secure(cookie.getSecure()) // Match the original scope.
                                    .sameSite("Lax").maxAge(0).build(); // Zero lifetime requests immediate removal.
                            response.addHeader(HttpHeaders.SET_COOKIE, expired.toString()); // Send the deletion rule.
                            response.setStatus(303); // See Other instructs the browser to follow with a GET.
                            response.setHeader(HttpHeaders.LOCATION, "/"); // Ignore user-provided destination URLs.
                        }))
                .authorizeHttpRequests(routes -> routes // Rules match in order, from specific to general.
                        .requestMatchers(HttpMethod.GET, "/dev/mail") // Only native tooling may inspect local previews.
                        .access((auth, context) -> new AuthorizationDecision(guard.allowsLocalInbox(context.getRequest())))
                        // update: A validated public root needs no user. The guard denies every other wildcard route.
                        .requestMatchers("/", "/internal/public-cv", "/api/v1/public/assets/*").access((auth, context) -> new AuthorizationDecision(
                                context.getRequest().getAttribute("hostedHandle") instanceof String))
                        // Select only the two private GET probes.
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness")
                        .access((auth, context) -> new AuthorizationDecision( // Only a loopback probe sees health.
                                // Check the direct socket peer even when the request contains proxy headers.
                                "127.0.0.1".equals(context.getRequest().getRemoteAddr())))
                        // List public read paths explicitly so new API routes start closed.
                        .requestMatchers(HttpMethod.GET, "/api/v1/config", Installation.LOGO_PATH,
                                BrowserSessionController.CSRF).permitAll() // Anonymous reads still pass the guard.
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/resend",
                                "/api/v1/auth/confirm", "/api/v1/auth/login", "/api/v1/auth/forgot",
                                "/api/v1/auth/reset", "/api/v1/public/reports").permitAll() // Guest writes require origin and CSRF proof.
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/providers", "/api/v1/handles/availability")
                        .permitAll() // update: Anonymous users can check one name without signing in.
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/provider/start", "/api/v1/auth/provider/finish")
                        .access((auth, context) -> new AuthorizationDecision(local)) // Simulator is strictly local.
                        .requestMatchers(HttpMethod.POST, "/api/v1/me/cv/publish", "/api/v1/me/cv/unpublish", "/api/v1/me/cv/decline",
                                "/api/v1/me/media", "/api/v1/auth/reauth", "/api/v1/auth/unlink",
                                "/api/v1/auth/email", "/api/v1/auth/email/confirm", "/api/v1/auth/revoke",
                                "/api/v1/handles", "/api/v1/me/handle/release", "/api/v1/me/domain/preview",
                                "/api/v1/me/connections/actions/*", // Cookie, origin and CSRF checks apply here.
                                "/api/v1/me/email/destination", "/api/v1/me/email/simulate", "/api/v1/me/email/sample",
                                "/api/v1/me/mail/preview", "/api/v1/me/mail/send", "/api/v1/admin/handles/*/suspend",
                                "/api/v1/admin/handles/*/restore", "/api/v1/admin/handles/*/dismiss") // update: The service also enforces ADMIN.
                        .access((auth, context) -> new AuthorizationDecision(accounts.live(auth.get())))
                        // update: Confirm an exact session preview only with a still-active account.
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/me/mail/*")
                        .access((auth, context) -> new AuthorizationDecision(accounts.live(auth.get())))
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/me/media/*", "/api/v1/me", "/api/v1/me/email", "/api/v1/me/mail/*")
                        .access((auth, context) -> new AuthorizationDecision(accounts.live(auth.get())))
                        .requestMatchers(HttpMethod.PUT, "/api/v1/me/cv", "/api/v1/me/domain", "/api/v1/me/email") // update: Both writes require a live grant.
                        .access((auth, context) -> new AuthorizationDecision(accounts.live(auth.get())))
                        .requestMatchers(HttpMethod.GET, "/api/v1/me/media/*", "/api/v1/auth/me", "/api/v1/me/cv", "/api/v1/me/cv/preview", "/api/v1/me/export", "/api/v1/me", "/api/v1/me/domain", "/api/v1/me/email",
                                "/api/v1/me/mail", "/api/v1/me/mail/*", "/api/v1/me/connections/approval",
                                "/api/v1/me/connections", "/api/v1/me/connections/actions", "/api/v1/admin/reports", "/api/v1/admin/operations") // update: Private account views.
                        .access((auth, context) -> new AuthorizationDecision(accounts.live(auth.get())))
                        .anyRequest().denyAll()) // Adding a controller alone never exposes it publicly.
                .build(); // Return the finished chain. The semicolon ends this multi-line statement.
    }
}
