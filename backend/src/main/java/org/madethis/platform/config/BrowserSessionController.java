/*
 * This controller gives a same-origin browser a CSRF request token on demand.
 * A cookie identifies a browser session and is attached automatically by the browser.
 * A request token is a separate value the page must deliberately send on a write.
 * Spring stores the underlying secret in the server session and masks the value it returns.
 * The page reads this JSON once and keeps the value in memory until the session changes.
 * Send it as X-CSRF-TOKEN on POST. A failed request must never trigger an automatic retry of a write.
 * The homepage reads the public configuration without calling this endpoint.
 */
package org.madethis.platform.config; // Keep HTTP policy and its small public contract together.

import org.springframework.security.web.csrf.CsrfToken; // Spring supplies a request-specific token object.
import org.springframework.web.bind.annotation.GetMapping; // Maps an HTTP GET to one method.
import org.springframework.web.bind.annotation.RestController; // Serializes the method result as a response body.

/** Anonymous visitors also need protection before their first sign-in request. */
@RestController // Spring registers the methods on this class as response-producing handlers.
class BrowserSessionController { // The class is visible within the configuration package.
    static final String CSRF = "/api/v1/auth/csrf"; // static shares one constant, final prevents reassignment.
    static final String LOGOUT = "/api/v1/auth/logout"; // Handled earlier by Spring's logout filter.

    /** A record is a small data carrier. Only its token component becomes part of the JSON contract. */
    record RequestToken(String token) {}

    /** Accessing the deferred token creates a server session only if this browser needs one. */
    @GetMapping(CSRF) // This annotation maps GET to the constant defined above.
    RequestToken csrf(CsrfToken token) { // The parameter comes from Spring. The result contains only the masked value.
        return new RequestToken(token.getToken()); // Never return the session ID or the entire security context.
    }
}
