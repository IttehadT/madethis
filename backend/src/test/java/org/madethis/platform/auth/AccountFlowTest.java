/*
 * This integration test behaves like a browser using the real Spring filter chain.
 * Every POST obtains a masked token from the same server session first.
 * Test accounts use random names at a reserved domain.
 * The mail worker runs independently, so tests wait briefly for a matching preview.
 * We assert the database state before and after each credential change.
 * Each example cleans up only the synthetic rows and attempts it created.
 * No network mail or external identity account is used.
 */
package org.madethis.platform.auth; // Test the internal catcher alongside public requests.

import static org.assertj.core.api.Assertions.assertThat; // Compare stored values and HTTP results.
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*; // Build GET and POST requests.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status; // Check status codes.

import java.util.Map; // Small JSON request bodies.
import java.util.UUID; // Fresh test identities.

import org.junit.jupiter.api.AfterEach; // Clean up even after failed assertions.
import org.junit.jupiter.api.Test; // Mark a test scenario.
import org.madethis.platform.PostgresIntegrationTest; // Isolated real PostgreSQL and application.
import org.springframework.beans.factory.annotation.Autowired; // Obtain the application beans.
import org.springframework.jdbc.core.JdbcTemplate; // Inspect durable effects independently.
import org.springframework.mock.web.MockHttpSession; // Carry a cookie-equivalent session across requests.
import org.springframework.test.web.servlet.MockMvc; // Invoke Spring MVC without a real socket.
import org.springframework.test.web.servlet.MvcResult; // Inspect returned headers and content.
import tools.jackson.databind.ObjectMapper; // Encode test input and decode responses.

class AccountFlowTest extends PostgresIntegrationTest {
    @Autowired MockMvc mvc; // Uses the real security chain.
    @Autowired JdbcTemplate db; // Reads only the isolated fixtures.
    @Autowired LocalMailCatcher inbox; // All messages stay in memory.
    @Autowired ObjectMapper json; // Same JSON parser used by Spring.
    private static final String HOST = "127.0.0.1:4200"; // Native Angular origin.
    private static final String ROOT = "/api/v1/auth/"; // One API prefix for all actions.
    private final String email = UUID.randomUUID() + "@example.test"; // Avoid earlier cooldowns.
    private final String password = "a long test passphrase"; // Synthetic test input.
    private final String peer = UUID.randomUUID().toString(); // Independent connected peer per test.

    private MvcResult send(MockHttpSession session, String action, Object body, int expected) throws Exception {
        var read = mvc.perform(get(ROOT + "csrf").session(session).header("Host", HOST)
                .with(r -> { r.setRemoteAddr(peer); return r; })).andExpect(status().isOk()).andReturn();
        String proof = json.readTree(read.getResponse().getContentAsString()).get("token").asString();
        return mvc.perform(post(ROOT + action).session(session).header("Host", HOST).header("Origin", "http://" + HOST)
                .header("X-CSRF-TOKEN", proof).contentType("application/json").content(json.writeValueAsBytes(body))
                .with(r -> { r.setRemoteAddr(peer); return r; })).andExpect(status().is(expected)).andReturn();
    }

    private String link(String recipient, String kind) throws Exception {
        for (int i = 0; i < 100; i++) { // A bounded wait accommodates the background mail worker.
            for (var message : inbox.messages().reversed()) {
                if (message.to().equals(recipient) && message.text().contains("#" + kind + "=")) {
                    return message.text().split("\n")[2].split("=")[1]; // Extract the fragment in memory.
                }
            }
            Thread.sleep(30); // Release the test thread briefly between checks.
        }
        throw new AssertionError("Local notification missing"); // Avoid printing a link or address.
    }

    @Test
    void onlyExplicitConfirmationCreatesACredential() throws Exception {
        var browser = new MockHttpSession(); // A new guest.
        send(browser, "register", Map.of("email", "broken"), 400); // Reject malformed addresses.
        send(browser, "register", Map.of("email", email), 202); // Queue the signup.
        String token = link(email, "verify-email"); // Reading this cannot activate the account.
        assertThat(db.queryForObject("SELECT status FROM platform.users WHERE email=?", String.class, email))
                .isEqualTo("PENDING"); // No login yet.
        send(browser, "confirm", Map.of("token", token, "password", "short"), 400); // Preserve the valid link.
        var body = Map.of("token", token, "password", password); // The mailbox owner chooses the password.
        send(browser, "confirm", body, 204); // Atomically consume the token and set the password.
        send(browser, "confirm", body, 400); // The identical proof cannot be replayed.
        assertThat(db.queryForObject("SELECT password_hash FROM platform.users WHERE email=? AND status='ACTIVE'",
                String.class, email)).startsWith("$argon2id$v=19$m=19456,t=2,p=1$").doesNotContain(password);
    }

    @Test
    void expiredProofCannotActivateAndResendRequiresAnExistingSignup() throws Exception {
        var browser = new MockHttpSession(); // Arrange a fresh identity.
        send(browser, "resend", Map.of("email", email), 202); // Unknown address stays private.
        send(browser, "register", Map.of("email", email), 202); // Same generic status.
        String token = link(email, "verify-email"); // The worker processes requests in order.
        db.update("""
                UPDATE platform.auth_tokens SET created_at=now()-interval '2 days', expires_at=now()-interval '1 day'
                WHERE user_id=(SELECT id FROM platform.users WHERE email=?)
                """, email); // Move the entire validity window into the past.
        send(browser, "confirm", Map.of("token", token, "password", password), 400);
        assertThat(db.queryForObject("SELECT count(*) FROM platform.users WHERE email=? AND password_hash IS NULL",
                Integer.class, email)).isOne(); // Expiry preserved the pending state.
    }

    @AfterEach
    void clean() {
        db.update("DELETE FROM platform.users WHERE email = ?", email); // Also removes dependent link digests.
        for (var message : inbox.messages()) {
            if (message.to().equals(email)) {
                db.update("DELETE FROM platform.account_mail_attempts WHERE request_id=?", message.requestId());
            }
        }
    }
}
