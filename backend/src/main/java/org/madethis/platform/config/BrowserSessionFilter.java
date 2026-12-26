/*
 * update: This guard runs once on a request before Spring loads a saved user.
 * A sibling profile can be on the same site while having a different origin.
 * Compare the browser's Origin with the exact scheme, host and port we accepted.
 * Reject unexpected forwarding headers before they can influence that decision.
 * Bound the number of session requests and writes per connected peer in a minute.
 * Tomcat handles idle expiry. This filter also checks total age, even for active sessions.
 * A surviving request still needs Spring's CSRF and endpoint permission checks.
 */
package org.madethis.platform.config; // The security configuration installs this filter exactly once.

import java.io.IOException; // The next handler may fail while reading or writing the connection.
import java.time.Clock; // The clock is passed in so tests can advance time without sleeping.
import java.time.Duration; // Express the absolute age in days before converting to milliseconds.
import java.util.HashMap; // Maps each recent peer address to a request count.
import java.util.Map; // Describes key and value types independently of the implementation.
import java.util.Set; // Tests exact membership in the configured list of hosts.

import org.madethis.platform.claim.HandlePolicy; // The same canonical spelling applies to hosts and claims.
import jakarta.servlet.FilterChain; // Calling doFilter hands the request to the next check.
import jakarta.servlet.ServletException; // The servlet API uses this checked exception for processing failures.
import jakarta.servlet.http.HttpServletRequest; // Incoming HTTP method, headers and session.
import jakarta.servlet.http.HttpServletResponse; // Outgoing status, headers and body.
import org.springframework.web.filter.OncePerRequestFilter; // Spring avoids repeated work on an internal dispatch.

/** Only the installation's own main hosts can reach browser routes. */
// final prevents another subclass. extends inherits Spring’s dispatch behavior.
final class BrowserSessionFilter extends OncePerRequestFilter {
    private static final long MAX_AGE = Duration.ofDays(7).toMillis(); // Session creation time uses milliseconds.
    private final java.util.Map<String,Integer> reports = new java.util.HashMap<>(); // Bounded like session peers.
    private static final int PER_MINUTE = 60; // Applies to session requests and writes, including failed attempts.
    private static final int MAX_PEERS = 2048; // Bound memory even when many different addresses make requests.

    private final String publicSuffix; // Exact domain and port following one public label.
    private final Set<String> hosts; // Each entry is an exact permitted Host header.
    private final String productionOrigin; // Local mode leaves this null because it accepts several loopback hosts.
    private final Clock clock; // A field keeps the constructor argument available to future requests.
    private final Map<String, Integer> searches = new HashMap<>(); // Independent allowance for public searches.
    private final Map<String, Integer> sessions = new HashMap<>(); // Keys are socket peers, never forwarded values.
    private long window = -1; // No minute has been seen on a newly started process.

    /** Build the allowlist once. No user-controlled subdomain is a member. */
    BrowserSessionFilter(String domain, boolean local, Clock clock) { // Java calls this constructor when the chain creates its guard.
        publicSuffix = "." + domain + (local ? ":8080" : ""); // Only the gateway exposes the local wildcard.
        productionOrigin = local ? null : "https://" + domain; // The browser omits the default HTTPS port.
        this.clock = clock; // Share one time source for expiry and rate limiting.
        hosts = local // The ternary expression chooses the entire set based on local mode.
                // Only these explicit local host and port combinations are valid.
                ? Set.of(domain + ":8080", "127.0.0.1:8080", "localhost:8080", "127.0.0.1:4200", "localhost:4200")
                : Set.of(domain, domain + ":443"); // HTTPS normally omits its default port.
    }

    /** Every early return ends this request before the next filter can perform a privileged action. */
    @Override // The compiler checks this signature against the superclass.
    // protected lets Spring call this inherited hook. void means the response is written in place.
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException { // Let servlet and connection failures reach the container.
        String path = request.getRequestURI(); // The query string is excluded.
        if (allowsLocalInbox(request)) { // This direct tool request uses the private backend port.
            chain.doFilter(request, response); // Authorization below checks the same strict condition again.
            return; // Never extend the set of normal browser hosts with this private port.
        }
        boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()); // || means OR.
        // && requires a read and one of the two parenthesized paths.
        if (read && (request.getHeader("Host") == null || "127.0.0.1:8081".equals(singleHeader(request, "Host")))
                && (path.equals("/actuator/health") || path.equals("/actuator/health/readiness"))) {
            chain.doFilter(request, response); // The separate authorization rule still requires a loopback peer.
            return; // The health request has already gone through the rest of the chain.
        }

        // Check authority before looking up a cookie. Duplicate headers are ambiguous and fail closed.
        String host = singleHeader(request, "Host"); // A String here holds the hostname and any explicit port.
        // Short-circuit OR prevents checking membership when the host is absent.
        if (host == null || request.getHeader("Forwarded") != null
                // An alternate forwarded authority is ambiguous, even if the main header passed.
                || request.getHeader("X-Forwarded-Host") != null) {
            response.setStatus(403); // The requested host cannot use the application.
            return; // Do not read an untrusted session on this path.
        }

        // Public requests must never fall through to session handling, even with a cookie.
        if (!hosts.contains(host)) {
            boolean visible = path.equals("/") || path.equals("/internal/public-cv")
                    || path.matches("/api/v1/public/assets/[a-f0-9-]{36}");
            String key = read && visible ? hostedLabel(host) : null; // Only one validated label may select a site.
            if (key == null) {
                response.setStatus(403); // Includes malformed, reserved, nested and foreign hosts.
                return;
            }
            request.setAttribute("hostedHandle", key); // Server-only attribute. A query parameter cannot supply it.
            chain.doFilter(request, response); // Only the neutral public handler can use this request.
            return;
        }

        // update: A public search costs one search slot even for an invalid label.
        boolean search = read && path.equals("/api/v1/handles/availability");
        // The parentheses keep both public routes subject to the same read-only test.
        boolean publicRead = search || read && (path.equals("/api/v1/config") || path.equals(Installation.LOGO_PATH)
                || path.equals("/api/v1/auth/providers")); // Static installation choices also read no user data.
        if ((search || !publicRead) && !admit(request.getRemoteAddr(), response, search, path.equals("/api/v1/public/reports"))) { // !admit means this peer has no remaining budget.
            response.setStatus(429); // Too Many Requests, with a Retry-After header from admit().
            return; // End processing immediately so the rejected attempt cannot allocate a session.
        }

        // A normal same-origin GET often lacks Origin. Writes must always supply exactly one matching value.
        String expected = productionOrigin == null ? "http://" + host : productionOrigin; // Include local ports.
        String origin = singleHeader(request, "Origin"); // The origin includes a scheme. The Host header alone does not.
        // Check every write and any read with an Origin, including repeated values.
        if ((!read || request.getHeader("Origin") != null) && !expected.equals(origin)) {
            response.setStatus(403); // Includes missing write origins, siblings, wrong ports and literal null.
            return; // Never fall through to the logout handler after rejecting an origin.
        }
        String site = request.getHeader("Sec-Fetch-Site"); // Modern browsers describe the initiating site.
        // A supplied browser hint must also name the same origin for session work.
        if (!publicRead && site != null && !"same-origin".equals(site)) {
            response.setStatus(403); // Do not let cross-site embeds create sessions.
            return; // Stop before issuing a token to an embedded page.
        }

        // false avoids allocating a session during a public read or a rejected request.
        var session = request.getSession(false); // The result can be null when the browser has no session.
        // Subtract creation time from current time. At the exact deadline the session is expired.
        if (session != null && clock.millis() - session.getCreationTime() >= MAX_AGE) {
            session.invalidate(); // Drop stored authentication and its CSRF secret together.
            session = null; // A later read may request a fresh anonymous session.
        }
        // Reject writes with no active session or ambiguous proof headers.
        if (!read && (session == null || singleHeader(request, "X-CSRF-TOKEN") == null)) {
            response.setStatus(403); // Require a session and a header. Spring verifies the actual token next.
            return; // The framework never handles a write that failed this preliminary check.
        }
        // update: A 64 KiB text body may expand to six JSON characters per byte when escaped.
        int limit=path.equals("/api/v1/me/mail/preview") || path.equals("/api/v1/me/mail/send") ? 409600 : 4096;
        if (path.equals("/api/v1/me/media")) limit=3*1024*1024; // update: Bound compressed input before decoding.
        if (path.equals("/api/v1/me/cv")) limit=251*1024; // update: 250 KiB draft plus the revision envelope.
        if (!read && (path.startsWith("/api/v1/auth/") || path.equals("/api/v1/handles")
                || path.equals("/api/v1/me") || path.startsWith("/api/v1/me/") || path.equals("/api/v1/public/reports") || path.startsWith("/api/v1/admin/")) && !path.equals(BrowserSessionController.LOGOUT)
                && (request.getContentLengthLong() < 0 || request.getContentLengthLong() > limit)) {
            response.setStatus(413); // Bound JSON before parsing, including unbounded chunked bodies.
            return;
        }
        chain.doFilter(request, response); // Only the next security rules can authorize this request.
    }

    /** Only the native development process may reveal previews. Browser and proxy traffic fail closed. */
    boolean allowsLocalInbox(HttpServletRequest request) {
        return productionOrigin == null && "/dev/mail".equals(request.getRequestURI()) // Exact path in local mode.
                && "GET".equals(request.getMethod()) && request.getQueryString() == null // Read the entire test inbox.
                && "127.0.0.1".equals(request.getRemoteAddr()) // Require the actual loopback socket peer.
                && "127.0.0.1:8081".equals(singleHeader(request, "Host")) // Exclude frontend and proxy hosts.
                && "preview".equals(singleHeader(request, "X-Local-Inbox")) // Require an explicit tool request.
                && request.getHeader("Origin") == null && request.getHeader("Sec-Fetch-Site") == null
                && request.getHeader("Forwarded") == null && request.getHeader("X-Forwarded-For") == null
                && request.getHeader("X-Forwarded-Host") == null; // Refuse attempts to relay another origin.
    }

    /** Return null when a header is missing or repeated. The caller decides whether absence is allowed. */
    private static String singleHeader(HttpServletRequest request, String name) { // static means this helper only needs its arguments.
        var values = request.getHeaders(name); // Enumeration lets us distinguish repeated header lines.
        if (!values.hasMoreElements()) return null; // No value.
        String first = values.nextElement(); // Read one item and advance to the next.
        return values.hasMoreElements() ? null : first; // A second value makes the header ambiguous.
    }

    /** synchronized protects the check and increment across Tomcat worker threads in this one JVM. */
    // A boolean result tells the caller whether it may proceed.
    private synchronized boolean admit(String peer, HttpServletResponse response, boolean search, boolean report) {
        var counts = report ? reports : search ? searches : sessions; // Pick one counter without charging the other.
        int limit = report ? 5 : search ? 20 : PER_MINUTE; // Smaller allowance for public enumeration.
        long seconds = clock.instant().getEpochSecond(); // Seconds since the Unix epoch.
        long minute = seconds / 60; // Integer division groups requests into fixed minute windows.
        if (minute != window) { // != starts a new window on the first request in a different minute.
            reports.clear(); // Guest reports have their own five-attempt budget.
            searches.clear(); // Both maps use the same clock.
            sessions.clear(); // Previous counters expire together. The map stays bounded.
            window = minute; // Start counting in the new minute.
        }
        int used = counts.getOrDefault(peer, 0); // A previously unseen peer starts at zero.
        // At capacity, existing peers may still use their remaining allowance.
        if (used >= limit || (used == 0 && counts.size() >= MAX_PEERS)) {
            response.setHeader("Retry-After", Long.toString(60 - seconds % 60)); // Seconds until the next window.
            return false; // Never grow the map beyond its limit.
        }
        counts.put(peer, used + 1); // Reserve this attempt before another thread can check the same counter.
        return true; // Continue outside the lock.
    }

    /** Match the whole authority before stripping the configured suffix. Never trim a Host header. */
    private String hostedLabel(String authority) {
        // Reject non-ASCII before case folding, just as the handle policy does for a typed name.
        if (!authority.chars().allMatch(c -> c > 32 && c < 127)) return null;
        String host = authority.toLowerCase(java.util.Locale.ROOT); // DNS names ignore ASCII case.
        if (productionOrigin != null && host.endsWith(":443")) {
            host = host.substring(0, host.length() - 4); // HTTPS may include its explicit default port.
        }
        if (!host.endsWith(publicSuffix)) return null; // Require the dot, exact domain and expected port.
        String label = host.substring(0, host.length() - publicSuffix.length()); // Extract the complete prefix.
        return HandlePolicy.normalize(label).orElse(null); // Dots inside the prefix cannot pass.
    }
}
