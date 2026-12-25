/*
 * Read these as examples of the browser contract, including its failure cases.
 * MockMvc exercises the real Spring filters with synthetic requests.
 * The first GET creates a session and retrieves a masked request token.
 * The next request must provide both the session and token from the correct origin.
 * Keep the token valid when testing origin failures so each test isolates one rule.
 * A fixed clock makes the seven-day cutoff and minute windows deterministic.
 * The Edge test independently checks how the browser handles real Set-Cookie headers.
 */
package org.madethis.platform.config; // Same package as the filter so tests can construct it directly.

import static org.assertj.core.api.Assertions.assertThat; // Fluent value assertions.
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get; // Build a GET request.
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post; // Build a POST request.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*; // Status, header and body checks.

import java.time.Clock; // Supply deterministic time for boundary tests.
import java.time.Duration; // Express durations without magic millisecond constants.
import java.time.Instant; // Represents an exact moment in time.
import java.time.ZoneOffset; // Select UTC for the frozen test clock.

import org.junit.jupiter.api.Test; // Marks methods JUnit should run.
import org.madethis.platform.PostgresIntegrationTest; // Reuse the isolated test environment.
import org.springframework.beans.factory.annotation.Autowired; // Spring injects the running test components.
import org.springframework.boot.web.server.Cookie; // Compare the SameSite enum directly.
import org.springframework.mock.env.MockEnvironment; // Supply explicit local or production mode.
import org.springframework.mock.web.MockHttpServletRequest; // Input for direct filter tests.
import org.springframework.mock.web.MockHttpServletResponse; // Captures the filter result.
import org.springframework.mock.web.MockHttpSession; // Carries server state between test requests.
import org.springframework.test.web.servlet.MockMvc; // Runs requests through the application in memory.
import tools.jackson.databind.ObjectMapper; // Read JSON exactly as a client would.

/** Integration tests share the same synthetic domain as the public configuration tests. */
class BrowserSessionTest extends PostgresIntegrationTest { // Reuse the synthetic application configuration for every test here.
    private static final String HOST = "profiles.test:8080"; // Allowed local gateway.
    private static final String ORIGIN = "http://" + HOST; // Scheme and port are both part of the origin.
    private static final String TOKEN = "X-CSRF-TOKEN"; // Only the request token travels in this header.
    @Autowired MockMvc mvc; // Exercises the real security chain.
    @Autowired ObjectMapper json; // Deserialize the response without exposing its contents in a log.

    @Test
    void onlyLocalModeAllowsExplicitPreviewRequests() {
        var request = new MockHttpServletRequest("GET", "/dev/mail"); // Start with a valid native tool read.
        request.addHeader("Host", "127.0.0.1:8081"); // Connect to the private backend port.
        request.addHeader("X-Local-Inbox", "preview"); // Signal explicit preview intent.
        var local = new BrowserSessionFilter("profiles.test", true, Clock.systemUTC()); // Local settings.
        var production = new BrowserSessionFilter("profiles.example", false, Clock.systemUTC()); // HTTPS settings.
        assertThat(local.allowsLocalInbox(request)).isTrue(); // Prove this is a valid control request.
        assertThat(production.allowsLocalInbox(request)).isFalse(); // Production refuses even loopback.
        request.addHeader("X-Forwarded-For", "192.0.2.2"); // Simulate a proxy on the same host.
        assertThat(local.allowsLocalInbox(request)).isFalse(); // No forwarding into the test inbox.
    }

    @Test // Start the successful browser flow.
    // throws allows a failed HTTP simulation to fail this example.
    void validLogoutInvalidatesTheSessionAndIgnoresUntrustedRedirects() throws Exception {
        // Make the first read with the permitted hostname and keep the result.
        var read = mvc.perform(get(BrowserSessionController.CSRF).header("Host", HOST))
                .andExpect(status().isOk()) // Anonymous clients can request protection.
                // A response containing proof must forbid storage in HTTP caches.
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn(); // Keep both the response and the server session from this request.
        var session = (MockHttpSession) read.getRequest().getSession(false); // A cast exposes isInvalid().
        // Read JSON bytes, select the token property and obtain its string value.
        String value = json.readTree(read.getResponse().getContentAsByteArray()).get("token").asString();

        // Supply a hostile return address. The sole destination must still be the home page.
        mvc.perform(post(BrowserSessionController.LOGOUT).session(session) // Attach the same session to a POST.
                        // Supply both the matching origin and the masked proof.
                        .header("Host", HOST).header("Origin", ORIGIN).header(TOKEN, value)
                        .param("next", "https://other.test")) // A proposed external destination must be ignored.
                .andExpect(status().isSeeOther()) // HTTP 303 changes the subsequent navigation to GET.
                .andExpect(header().string("Location", "/")); // The Location header must stay on the application home path.
        assertThat(session.isInvalid()).isTrue(); // Deleting a browser cookie alone would fail this check.

        // The old value has no effect after its server-side session is gone.
        mvc.perform(post(BrowserSessionController.LOGOUT).header("Host", HOST) // Attempt replay without a valid session.
                        .header("Origin", ORIGIN).header(TOKEN, value)) // Keep the old origin and token so only the session is missing.
                .andExpect(status().isForbidden()); // Require an HTTP 403 response.
    }

    @Test // Start the negative-origin and invalid-token examples.
    // Use independent failures to show the checks are both required.
    void correctProofCannotAuthorizeASiblingAndBadProofCannotAuthorizeTheMainOrigin() throws Exception {
        // Create an anonymous session at the allowed host.
        var read = mvc.perform(get(BrowserSessionController.CSRF).header("Host", HOST)).andReturn();
        var session = (MockHttpSession) read.getRequest().getSession(false); // Reuse one valid session.
        // Keep its real proof while varying the origin.
        String value = json.readTree(read.getResponse().getContentAsByteArray()).get("token").asString();

        // Missing origin, a sibling, another port, a different scheme and two origins must all fail.
        // Loop over the invalid headers. Java null means the header will be absent.
        for (String origin : new String[]{null, "http://ada.profiles.test:8080", "http://profiles.test:4200",
                // The text null is an actual header string. The last sentinel triggers two values.
                "https://" + HOST, "null", ORIGIN + ".other.test", "duplicate"}) {
            // The target is correct throughout this loop, even when the source is wrong.
            var write = post(BrowserSessionController.LOGOUT).session(session).header("Host", HOST).header(TOKEN, value);
            // Duplicate origins are rejected even if each value looks correct.
            if ("duplicate".equals(origin)) write.header("Origin", ORIGIN, ORIGIN);
            else if (origin != null) write.header("Origin", origin); // null omits the header entirely.
            mvc.perform(write).andExpect(status().isForbidden()); // A correct token alone cannot authorize a write.
        }

        // Keep the origin correct and change only the CSRF proof.
        // Create an otherwise valid logout attempt without the proof header.
        mvc.perform(post(BrowserSessionController.LOGOUT).session(session).header("Host", HOST).header("Origin", ORIGIN))
                .andExpect(status().isForbidden()); // No header.
        // Try again with the same server session.
        mvc.perform(post(BrowserSessionController.LOGOUT).session(session).header("Host", HOST)
                        // This time supply an invalid value rather than omitting the header.
                        .header("Origin", ORIGIN).header(TOKEN, "invalid"))
                .andExpect(status().isForbidden()); // A forged header still reaches Spring's verifier.
        assertThat(session.isInvalid()).isFalse(); // None of these failures was allowed to perform logout.
    }

    @Test // Verify read-only routes do not accidentally create or expose a session.
    // Exercise host validation independently of any login.
    void sessionReadsAreHostRestrictedAndOrdinaryConfigReadsStayStateless() throws Exception {
        // The public metadata request should leave the browser anonymous.
        var page = mvc.perform(get("/api/v1/config").header("Host", HOST)).andReturn();
        assertThat(page.getRequest().getSession(false)).isNull(); // false means observe without creating a session.
        String path = BrowserSessionController.CSRF; // Keep the same URL for all denied requests.
        // A profile subdomain cannot initiate a main application session.
        mvc.perform(get(path).header("Host", "ada." + HOST)).andExpect(status().isForbidden());
        // A forwarded authority cannot override the requested host.
        mvc.perform(get(path).header("Host", HOST).header("X-Forwarded-Host", HOST)).andExpect(status().isForbidden());
        // The browser may label a sibling same-site even though its origin differs.
        mvc.perform(get(path).header("Host", HOST).header("Sec-Fetch-Site", "same-site"))
                .andExpect(status().isForbidden()); // A sibling can be same-site.
        // Test ordinary navigation to the write-only logout address.
        mvc.perform(get(BrowserSessionController.LOGOUT).header("Host", HOST))
                .andExpect(status().isForbidden()); // A link or crawler must never log a user out.
    }

    @Test // Inspect the deployment policy without contacting any live host.
    void productionCookiesAreHostOnlyAndIdleExpiryIsThirtyMinutes() { // Check the factory result used to configure the real web server.
        var policy = new HttpSecurityConfiguration(); // Inspect server settings without requiring HTTPS locally.
        // A simulated environment selects only the production settings branch.
        var session = policy.browserSession(new MockEnvironment().withProperty("APP_ENV", "production"));
        assertThat(session.getTimeout()).isEqualTo(Duration.ofMinutes(30)); // Container-managed inactivity.
        var cookie = session.getCookie(); // Inspect the flags that Tomcat will receive.
        assertThat(cookie.getName()).isEqualTo("__Host-session"); // The production cookie uses the host-restricted prefix.
        assertThat(cookie.getHttpOnly()).isTrue(); // Page scripts must not read the identifier.
        assertThat(cookie.getSecure()).isTrue(); // Production sends only over HTTPS.
        assertThat(cookie.getDomain()).isNull(); // No parent-domain sharing.
        assertThat(cookie.getPath()).isEqualTo("/"); // Use the whole application path as required by the prefix.
        // A top-level GET back from an identity provider can include this cookie.
        assertThat(cookie.getSameSite()).isEqualTo(Cookie.SameSite.LAX);
    }

    @Test // Start an absolute expiry test independent of idle timeout.
    // The test clock moves to the exact boundary without sleeping.
    void aSessionCannotOutliveSevenDaysEvenWithRegularActivity() throws Exception {
        var session = new MockHttpSession(); // Start a session now, then pretend seven days passed.
        // Convert Java milliseconds to an Instant and move it forward by seven days.
        var cutoff = Instant.ofEpochMilli(session.getCreationTime()).plus(Duration.ofDays(7));
        // Freeze time at the cutoff and construct the real guard.
        var guard = new BrowserSessionFilter("profiles.test", true, Clock.fixed(cutoff, ZoneOffset.UTC));
        // Use a state-changing request so the guard needs an active session.
        var request = new MockHttpServletRequest("POST", BrowserSessionController.LOGOUT);
        request.setSession(session); // Attach the old session even though a request just arrived.
        request.addHeader("Host", HOST); // Supply the valid local destination.
        request.addHeader("Origin", ORIGIN); // Supply the expected source origin.
        request.addHeader(TOKEN, "irrelevant"); // Age must reject it before the next check.
        var response = new MockHttpServletResponse(); // Capture response changes without running a network server.
        // If the next filter runs at all, the expiry guard failed.
        guard.doFilter(request, response, (req, res) -> { throw new AssertionError("Expired session reached MVC"); });
        assertThat(response.getStatus()).isEqualTo(403); // The write must be denied.
        assertThat(session.isInvalid()).isTrue(); // The old session must have been actively destroyed.
    }

    @Test // Run a burst against a fresh counter map.
    void peerBudgetRejectsOnlyTheExhaustedPeer() throws Exception { // Test isolation across connected peers at the allowed boundary.
        // Freeze time at the start of a minute so no requests spill into another window.
        var guard = new BrowserSessionFilter("profiles.test", true, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        for (int i = 1; i <= 62; i++) { // First 60 pass. Attempt 61 fails. Attempt 62 uses a fresh peer.
            // Build a new request each time to simulate separate visits.
            var request = new MockHttpServletRequest("GET", BrowserSessionController.CSRF);
            request.addHeader("Host", HOST); // Keep the accepted destination constant.
            request.setRemoteAddr(i == 62 ? "192.0.2.2" : "192.0.2.1"); // Synthetic addresses reserved for examples.
            var response = new MockHttpServletResponse(); // Start with a fresh response on every iteration.
            // The final lambda stands in for the next allowed handler.
            guard.doFilter(request, response, (req, res) -> res.getWriter().write("accepted"));
            assertThat(response.getStatus()).isEqualTo(i == 61 ? 429 : 200); // HTTP 429 means slow down.
            // A peer at the beginning of this fixed window must wait one full minute.
            if (i == 61) assertThat(response.getHeader("Retry-After")).isEqualTo("60");
        }
    }

    @Test // Separate search throttling must leave sign-in usable.
    void searchBudgetIsIndependent() throws Exception {
        var guard = new BrowserSessionFilter("profiles.test", true, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        for (int i = 1; i <= 22; i++) { // Exhaust search, then ask for session proof.
            String path = i == 22 ? BrowserSessionController.CSRF : "/api/v1/handles/availability";
            var request = new MockHttpServletRequest("GET", path); // Reuse the default socket peer.
            request.addHeader("Host", HOST); // Valid local host.
            var response = new MockHttpServletResponse(); // Fresh response for this attempt.
            guard.doFilter(request, response, (req, res) -> res.getWriter().write("ok"));
            assertThat(response.getStatus()).isEqualTo(i == 21 ? 429 : 200); // Only search 21 fails.
            if (i == 21) assertThat(response.getHeader("Retry-After")).isEqualTo("60"); // Full minute remaining.
        }
    }
}
