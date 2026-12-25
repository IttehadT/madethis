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
import static org.mockito.Mockito.*; // Change only the simulated provider's external profile response.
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
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean GitHubIdentity github; // Stub only external data.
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

    private void profile(MockHttpSession session, int expected) throws Exception {
        mvc.perform(get(ROOT + "me").session(session).header("Host", HOST)).andExpect(status().is(expected));
    }

    @Test
    void recoveryRevokesTwoBrowsersAndAnyOtherGrants() throws Exception {
        var first = new MockHttpSession(); // A guest with a known anonymous ID.
        var second = new MockHttpSession(); // Simulate another signed-in device.
        var credentials = Map.of("email", email, "password", password);
        send(first, "register", Map.of("email", email), 202);
        String proof = link(email, "verify-email"); // Wait until pending signup is durable.
        send(first, "login", credentials, 401); // An unverified account cannot log in.
        send(first, "confirm", Map.of("token", proof, "password", password), 204);
        String anonymous = first.getId(); // Track the pre-login session ID.
        send(first, "login", credentials, 204);
        assertThat(first.getId()).isNotEqualTo(anonymous); // Session fixation protection.
        send(second, "login", credentials, 204);
        profile(first, 200);
        profile(second, 200); // Both sessions are live.
        db.update("""
                INSERT INTO platform.access_grants(user_id,kind,method)
                SELECT id,'MCP','fixture' FROM platform.users WHERE email=?
                """, email); // Simulate a future authorization without issuing a real bearer token.
        var guest = new MockHttpSession();
        send(guest, "forgot", Map.of("email", "missing@example.test"), 202); // Identical status for unknown.
        send(guest, "forgot", Map.of("email", email), 202);
        var reset = Map.of("token", link(email, "reset-password"), "password", password + " changed");
        send(guest, "reset", reset, 204);
        send(guest, "reset", reset, 400); // A recovery token also works only once.
        profile(first, 403);
        profile(second, 403); // Both stale credentials fail without needing a server restart.
        assertThat(db.queryForObject("""
                SELECT count(*) FROM platform.access_grants WHERE user_id=(SELECT id FROM platform.users WHERE email=?)
                """, Integer.class, email)).isZero(); // Includes the MCP fixture.
        send(guest, "login", credentials, 401); // Old password has stopped working.
        send(guest, "login", Map.of("email", email, "password", reset.get("password")), 204);
        send(guest, "logout", Map.of(), 303); // Spring terminates the session and redirects home.
        assertThat(guest.isInvalid()).isTrue();
    }

    @Test
    void repeatedCredentialWorkIsLimited() {
        var policy = new PasswordPolicy(); // Use one isolated peer bucket.
        for (int i = 0; i < 12; i++) policy.admit(peer); // Spend this minute's capacity.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> policy.admit(peer))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("429"); // Hashing never starts on denial.
    }

    private LocalAuthorization.Reply start(MockHttpSession browser, String provider, String action) throws Exception {
        var result = send(browser, "provider/start", Map.of("provider", provider, "action", action), 200);
        var challenge = json.readValue(result.getResponse().getContentAsString(), LocalAuthorization.Challenge.class);
        return new LocalAuthorization.Reply(challenge.state(), challenge.code(), false); // Approve the fixture.
    }

    private void githubProfile(long id, String address) {
        var privateEmail = new GitHubIdentity.Email(address, true, true); // The public profile contains no email.
        doReturn(GitHubIdentity.profile(id, java.util.List.of(privateEmail))).when(github).localProfile();
    }

    @Test
    void githubUsesStableSubjectAndNeverMergesAnEmailCollision() throws Exception {
        githubProfile(42L, email); // A verified private address from the separate list.
        var first = new MockHttpSession();
        send(first, "provider/finish", start(first, "github", "login"), 204);
        profile(first, 200);
        githubProfile(42L, "new-address@example.test"); // A change of email cannot move account ownership.
        var returning = new MockHttpSession();
        send(returning, "provider/finish", start(returning, "github", "login"), 204);
        profile(returning, 200);
        githubProfile(43L, email); // Another subject presenting the original address must link explicitly.
        var stranger = new MockHttpSession();
        send(stranger, "provider/finish", start(stranger, "github", "login"), 409);
        profile(stranger, 403);
        assertThat(db.queryForObject("SELECT count(*) FROM platform.auth_identities WHERE subject='43'",
                Integer.class)).isZero(); // No silent association.
    }

    @Test
    void failedProviderResponsesAndCancelledOrForgedCallbacksCreateNoSession() throws Exception {
        var browser = new MockHttpSession();
        var cancelled = start(browser, "github", "login");
        send(browser, "provider/finish", new LocalAuthorization.Reply(cancelled.state(), cancelled.code(), true), 204);
        send(browser, "provider/finish", cancelled, 400); // Even cancelled intents cannot be replayed.
        var pending = start(browser, "github", "login");
        send(browser, "provider/finish", new LocalAuthorization.Reply("wrong", pending.code(), false), 400);
        doThrow(new org.springframework.web.client.ResourceAccessException("simulated outage")).when(github).localProfile();
        send(browser, "provider/finish", start(browser, "github", "login"), 503);
        profile(browser, 403);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> GitHubIdentity.profile(1, java.util.List.of()))
                .hasMessageContaining("401"); // No usable mailbox.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> GitHubIdentity.profile(1,
                java.util.List.of(new GitHubIdentity.Email(email, true, false)))).hasMessageContaining("401");
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean GoogleIdentity google; // Stub token issuance only.

    @Test
    void googleRequiresASignedTokenForThisBrowserAndClient() throws Exception {
        var browser = new MockHttpSession();
        var wrongBrowser = new MockHttpSession();
        var original = start(browser, "google", "login");
        send(wrongBrowser, "provider/finish", original, 400); // A different session has no matching intent.
        doAnswer(call -> google.sign(call.getArgument(0), "local-google", email, true, java.time.Instant.now()))
                .when(google).issue(anyString()); // Use a unique synthetic address with a real signature.
        send(browser, "provider/finish", original, 204);
        profile(browser, 200); // A valid issuer, subject, nonce and verified address created a session.
        assertThat(db.queryForObject("SELECT count(*) FROM platform.auth_identities WHERE provider='google' AND user_id="
                + "(SELECT id FROM platform.users WHERE email=?)", Integer.class, email)).isOne();
    }

    @Test
    void invalidGoogleClaimsAndOutageFailClosed() throws Exception {
        var browser = new MockHttpSession();
        var now = java.time.Instant.now();
        doAnswer(call -> google.sign("incorrect", "local-google", email, true, now)) // Nonce from another login.
                .doAnswer(call -> google.sign(call.getArgument(0), "another-client", email, true, now))
                .doAnswer(call -> google.sign(call.getArgument(0), "local-google", email, false, now))
                .doAnswer(call -> google.sign(call.getArgument(0), "local-google", email, true, now.minusSeconds(600)))
                .doReturn("invalid.token.value") // No usable signature.
                .doThrow(new org.springframework.web.client.ResourceAccessException("simulated provider down"))
                .when(google).issue(anyString());
        for (int i = 0; i < 5; i++) { // Each failed callback requires a new state and nonce.
            send(browser, "provider/finish", start(browser, "google", "login"), 401);
        }
        send(browser, "provider/finish", start(browser, "google", "login"), 503); // Provider unavailable.
        profile(browser, 403); // No invalid result may establish a local login.
    }

    private final String next = UUID.randomUUID() + "@example.test"; // Replacement mailbox owned by this test.
    private final UUID passwordOwner = UUID.randomUUID(); // Separate from a simulated provider's account.
    @Autowired PasswordPolicy policy; // Encode all fixtures using the real password encoder.

    private MockHttpSession passwordBrowser() throws Exception {
        db.update("""
                INSERT INTO platform.users(id,email,email_verified_at,password_hash,status)
                VALUES(?,?,now(),?,'ACTIVE') ON CONFLICT(id) DO NOTHING
                """, passwordOwner, email, policy.encode(password)); // Two browsers share this one owner.
        var session = new MockHttpSession();
        send(session, "login", Map.of("email", email, "password", password), 204);
        return session;
    }

    private UUID grant(MockHttpSession browser) throws Exception {
        var result = mvc.perform(get(ROOT + "me").session(browser).header("Host", HOST))
                .andExpect(status().isOk()).andReturn(); // Access only the caller's devices.
        var devices = json.readTree(result.getResponse().getContentAsString()).path("devices");
        for (var device : devices) {
            if (device.path("current").asBoolean()) return UUID.fromString(device.path("id").asString());
        }
        throw new AssertionError("Missing current device");
    }

    @Test
    void emailChangeRequiresRecentProofAndTheInitiatingBrowser() throws Exception {
        var first = passwordBrowser();
        var other = passwordBrowser(); // Another browser for the same owner.
        send(first, "email", Map.of("email", next), 428); // Login alone is insufficient.
        send(first, "reauth", Map.of("password", "incorrect"), 401);
        send(first, "reauth", Map.of("password", password), 204);
        send(first, "email", Map.of("email", next), 202);
        var proof = Map.of("token", link(next, "change-email"));
        send(other, "email/confirm", proof, 400); // Right account, wrong browser grant.
        assertThat(db.queryForObject("SELECT email FROM platform.users WHERE id=?", String.class, passwordOwner))
                .isEqualTo(email); // The old verified email remains authoritative.
        send(first, "email/confirm", proof, 204);
        send(first, "email/confirm", proof, 400); // One successful use only.
        profile(other, 403); // Other grants have been revoked.
        assertThat(db.queryForObject("SELECT email FROM platform.users WHERE id=?", String.class, passwordOwner))
                .isEqualTo(next);
    }

    @Test
    void revocationIsScopedAndAResetCancelsThePendingChange() throws Exception {
        var first = passwordBrowser();
        var other = passwordBrowser();
        send(first, "reauth", Map.of("password", password), 204);
        send(first, "revoke", Map.of("grant", grant(first)), 409); // The current device uses logout.
        send(first, "revoke", Map.of("grant", grant(other)), 204);
        profile(other, 403);
        send(first, "email", Map.of("email", next), 202);
        send(first, "forgot", Map.of("email", email), 202);
        send(first, "reset", Map.of("token", link(email, "reset-password"), "password", password+"2"), 204);
        assertThat(db.queryForObject("SELECT count(*) FROM platform.pending_email_changes WHERE user_id=?",
                Integer.class, passwordOwner)).isZero(); // Foreign-key cascade cancelled the change.
        profile(first, 403);
    }

    @Test
    void linkingNeedsARecentCheckAndProtectsTheFinalMethod() throws Exception {
        githubProfile(71L, email); // A provider-only user has no password fallback.
        var browser = new MockHttpSession();
        send(browser, "provider/finish", start(browser, "github", "login"), 204);
        send(browser, "provider/start", Map.of("provider","google","action","link"), 428);
        githubProfile(72L, next);
        send(browser, "provider/finish", start(browser, "github", "reauth"), 401); // Wrong subject.
        githubProfile(71L, email);
        send(browser, "provider/finish", start(browser, "github", "reauth"), 204);
        send(browser, "unlink", Map.of("provider", "github"), 409); // The last method must remain.
        send(browser, "provider/finish", start(browser, "google", "link"), 204); // Different verified email is fine.
        send(browser, "unlink", Map.of("provider", "github"), 204);
        send(browser, "unlink", Map.of("provider", "google"), 409);
        var again = new MockHttpSession();
        send(again, "provider/finish", start(again, "google", "login"), 204);
        profile(again, 200); // The linked Google subject now signs into the original account.
    }

    @Test
    void anotherOwnersGrantAndExpiredReauthenticationAreRejected() throws Exception {
        var browser = passwordBrowser();
        githubProfile(88L, next);
        var stranger = new MockHttpSession();
        send(stranger, "provider/finish", start(stranger, "github", "login"), 204);
        send(browser, "reauth", Map.of("password",password), 204);
        send(browser, "revoke", Map.of("grant",grant(stranger)), 409); // Exact owner predicate prevents removal.
        send(browser, "provider/finish", start(browser, "github", "link"), 409); // Cannot steal an existing subject.
        profile(stranger, 200);
        db.update("UPDATE platform.access_grants SET reauthenticated_at=now()-interval '6 minutes' WHERE user_id=?",
                passwordOwner);
        send(browser, "email", Map.of("email", next), 428); // Expired checks cannot unlock new changes.
    }

    @Autowired AccountTokens accountTokens; // Issue independent recovery proofs for the same owner.
    @Autowired AccountSessions sessions; // Exercise the real transaction and grant cleanup.
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    @Test
    void competingRecoveryLinksCannotBothChangeThePassword() throws Exception {
        var oldBrowser = passwordBrowser(); // Both independent proofs refer to this password account.
        var start = new java.util.concurrent.CyclicBarrier(2); // Release the workers together.
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var attempts = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int index = 0; index < 2; index++) {
                String token = tx.execute(t -> accountTokens.issue(passwordOwner, AccountTokens.Purpose.RESET_PASSWORD));
                attempts.add(pool.submit(() -> {
                    start.await(5, java.util.concurrent.TimeUnit.SECONDS);
                    try {
                        sessions.reset(token, password + " replacement", peer);
                        return true; // Only one transaction may change the password.
                    } catch (org.springframework.web.server.ResponseStatusException rejected) {
                        assertThat(rejected.getStatusCode().value()).isEqualTo(400); // Superseded proof.
                        return false;
                    }
                }));
            }
            assertThat(java.util.List.of(attempts.getFirst().get(10, java.util.concurrent.TimeUnit.SECONDS),
                    attempts.getLast().get(10, java.util.concurrent.TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        profile(oldBrowser, 403); // The winning transaction also revoked the original session.
    }

    @Test
    void resendReusesThePendingAccountAndRetiresAnyOlderLink() throws Exception {
        db.update("INSERT INTO platform.users(id,email) VALUES(?,?)", passwordOwner, email); // An earlier signup.
        String old = tx.execute(t -> accountTokens.issue(passwordOwner, AccountTokens.Purpose.VERIFY_EMAIL));
        var browser = new MockHttpSession();
        send(browser, "resend", Map.of("email", email.toUpperCase(java.util.Locale.ROOT)), 202);
        String newer = link(email, "verify-email"); // Delivery uses the stored address, preserving its spelling.
        send(browser, "confirm", Map.of("token", newer, "password", password), 204);
        send(browser, "confirm", Map.of("token", old, "password", password), 400); // First confirmation retired both.
        assertThat(db.queryForObject("SELECT count(*) FROM platform.users WHERE email_normalized=? AND id=? AND status='ACTIVE'",
                Integer.class, email, passwordOwner)).isOne(); // Resend never replaced the original account.
    }

    @AfterEach
    void clean() {
        db.update("DELETE FROM platform.users WHERE email IN (?, ?)", email, next); // Both synthetic addresses.
        for (var message : inbox.messages()) {
            if (message.to().equals(email) || message.to().equals(next)) {
                db.update("DELETE FROM platform.account_mail_attempts WHERE request_id=?", message.requestId());
            }
        }
    }
}
