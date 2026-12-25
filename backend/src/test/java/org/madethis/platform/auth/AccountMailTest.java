/*
 * These tests exercise account mail with the real Spring transaction manager and PostgreSQL.
 * Arrange an isolated account or a history of synthetic attempts, then request a link.
 * Assert what reached the local catcher and what the database actually committed.
 * The race uses separate accounts so a shared user lock cannot hide a quota bug.
 * Every test uses random addresses at a reserved test domain and the local transport.
 * No production credentials, delivery network or live provider accounts are involved.
 * The last helpers build fixtures and remove them from the isolated test database.
 */
package org.madethis.platform.auth; // Exercise package-private account APIs exactly like the next signup service.

import static org.assertj.core.api.Assertions.assertThat; // Compare a value to its expected result.
import static org.assertj.core.api.Assertions.assertThatThrownBy; // Verify a forbidden transaction fails.
import static org.madethis.platform.auth.AccountTokens.Purpose.RESET_PASSWORD; // Recovery budget.
import static org.madethis.platform.auth.AccountTokens.Purpose.VERIFY_EMAIL; // Verification budget.
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get; // Simulate a read.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*; // Match response status and headers.

import java.sql.SQLException; // Check PostgreSQL's exact lock-timeout code.
import java.util.ArrayList; // Track test owners for cleanup.
import java.util.List; // Collect both race results without choosing a winner.
import java.util.UUID; // Keep independent tests from sharing the same addresses.
import java.util.concurrent.CyclicBarrier; // Release two workers at the same point.
import java.util.concurrent.Executors; // Run the workers on separate threads.
import java.util.concurrent.TimeUnit; // Bound waits if a worker fails.

import org.junit.jupiter.api.AfterEach; // Run cleanup after assertions, including failed ones.
import org.junit.jupiter.api.BeforeEach; // Guard the test-only shared budget before writing fixtures.
import org.junit.jupiter.api.Test; // JUnit runs each marked method independently.
import org.junit.jupiter.api.extension.ExtendWith; // Add console capture for the privacy assertions.
import org.madethis.platform.PostgresIntegrationTest; // Provides a real isolated database and MockMvc.
import org.springframework.beans.factory.annotation.Autowired; // Inject Spring beans into the test.
import org.springframework.boot.test.system.CapturedOutput; // Read the console output from this test.
import org.springframework.boot.test.system.OutputCaptureExtension; // Capture console messages while a test runs.
import org.springframework.jdbc.core.JdbcTemplate; // Arrange and inspect committed rows.
import org.springframework.test.web.servlet.MockMvc; // Exercise the actual security filter chain.
import org.springframework.transaction.IllegalTransactionStateException; // Signals a forbidden outer transaction.
import org.springframework.transaction.support.TransactionTemplate; // Simulate the caller redeeming a link.

@ExtendWith(OutputCaptureExtension.class) // The log test can now ask JUnit for a CapturedOutput parameter.
class AccountMailTest extends PostgresIntegrationTest {
    @Autowired AccountMailService mail; // Entry point used by the account workflows.
    @Autowired AccountMailRepository attempts; // Allow a direct rollback and cooldown demonstration.
    @Autowired AccountTokens tokens; // Redeem the issued secret with the real digest lookup.
    @Autowired LocalMailCatcher inbox; // Delivery never leaves this JVM.
    @Autowired TransactionTemplate transactions; // Own the transaction when testing low-level methods.
    @Autowired JdbcTemplate jdbc; // Query this test's tables directly.
    @Autowired MockMvc mvc; // Send requests in memory.

    private final List<UUID> owners = new ArrayList<>(); // JUnit makes a fresh list per method.
    private final String peer = UUID.randomUUID().toString(); // A unique stand-in for a direct network peer.
    private boolean ownsBudget; // Leave a pre-existing history untouched if the fixture check fails.

    @BeforeEach
    void requireEmptyTestBudget() {
        assertThat(total()).as("Use an isolated test database with an empty mail budget").isZero();
        ownsBudget = true; // Only a test that started empty may remove its global fixture rows.
    }

    @Test
    void captureUsesStoredAddressAndACommittedSingleUseLink(CapturedOutput output) {
        UUID owner = account(false); // Arrange a pending signup.
        assertThat(mail.request(owner, VERIFY_EMAIL, peer)).isTrue(); // Act through the real service.
        var message = latest(); // Look at the same message that a local developer would see.
        assertThat(message.from()).isEqualTo("accounts@notify.profiles.test"); // Derived from this installation.
        assertThat(message.to()).isEqualTo(owner + "@example.test"); // The database supplied this address.
        assertThat(message.subject()).isEqualTo("Verify your email for Example"); // Brand came from the fixture.
        String link = message.text().split("\n")[2]; // The third line of plain text is the URL.
        assertThat(link).startsWith("http://127.0.0.1:4200/#verify-email="); // Fragment stays with the browser.
        assertThat(message.html()).contains(link, "24 hours"); // Both formats carry the same link.
        String secret = link.substring(link.indexOf('=') + 1); // Keep the raw secret in memory only.
        transactions.executeWithoutResult(transaction -> { // Redeem in the future confirmation transaction.
            assertThat(tokens.consume(secret, RESET_PASSWORD)).isEmpty(); // Wrong purpose cannot claim it.
            assertThat(tokens.consume(secret, VERIFY_EMAIL)).contains(owner); // The digest was committed.
            assertThat(tokens.consume(secret, VERIFY_EMAIL)).isEmpty(); // Replaying the same link fails.
        });
        assertThat(jdbc.queryForObject("SELECT status FROM platform.account_mail_attempts", String.class))
                .isEqualTo("CAPTURED"); // Local capture never claims provider acceptance.
        assertThat(output.getAll()).contains(message.requestId().toString(), "status=CAPTURED")
                .doesNotContain(message.to(), secret, peer, message.subject()); // Only safe event data is logged.
        assertThat(message.toString()).doesNotContain(secret, message.to()); // Even accidental logging is redacted.
    }

    @Test
    void onlyEligibleAccountsCanReceiveTheCorrectTemplate() {
        UUID pending = account(false); // An unverified account cannot recover a password.
        UUID active = account(true); // A verified password account can.
        assertThat(mail.request(pending, RESET_PASSWORD, peer)).isFalse(); // Wrong state.
        assertThat(mail.request(active, VERIFY_EMAIL, peer)).isFalse(); // Already verified.
        assertThat(mail.request(UUID.randomUUID(), VERIFY_EMAIL, peer)).isFalse(); // Unknown account.
        jdbc.update("UPDATE platform.users SET email = 'bad,other@example.test' WHERE id = ?", pending);
        assertThat(mail.request(pending, VERIFY_EMAIL, peer)).isFalse(); // Reject a list-like address.
        assertThat(total()).isZero(); // Ineligible requests are free and produce no token.
        assertThat(mail.request(active, RESET_PASSWORD, peer)).isTrue(); // The correct action is permitted.
        assertThat(latest().text()).contains("/#reset-password=", "30 minutes"); // Purpose-specific deadline.
        assertThat(total()).isOne(); // Charge only that one eligible attempt.
    }

    @Test
    void simultaneousSignupsShareTheLastSlotAndLeaveRecoveryRoom() throws Exception {
        seed(62, "VERIFY_EMAIL", 0); // Arrange one verification slot left in the UTC day.
        UUID first = account(false); // Different users avoid serializing on the same account row.
        UUID second = account(false);
        var start = new CyclicBarrier(2); // Neither thread proceeds until both have arrived.
        try (var workers = Executors.newFixedThreadPool(2)) { // Close both workers even on test failure.
            var left = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS); // Bound both barrier waits.
                return mail.request(first, VERIFY_EMAIL, peer); // Compete on the first connection.
            });
            var right = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return mail.request(second, VERIFY_EMAIL, peer); // Compete on the second connection.
            });
            assertThat(List.of(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false); // Either worker may win, exactly one succeeds.
        }
        assertThat(total()).isEqualTo(63); // Verification reached its daily ceiling.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform.auth_tokens WHERE user_id IN (?, ?)",
                Integer.class, first, second)).isOne(); // The loser received no token.
        assertThat(mail.request(account(true), RESET_PASSWORD, peer)).isTrue(); // Recovery still works.
        seed(26, "RESET_PASSWORD", 0); // Fill the remaining daily capacity.
        assertThat(mail.request(account(true), RESET_PASSWORD, peer)).isFalse(); // Even recovery has a hard cap.
        assertThat(total()).isEqualTo(90); // Every attempt stays charged.
    }

    @Test
    void independentConnectionsCannotReserveWhileAnotherWriterHoldsTheLastSlot() {
        seed(62, "VERIFY_EMAIL", 0); // Bypass the in-memory limiter to test PostgreSQL alone.
        try (var worker = Executors.newSingleThreadExecutor()) {
            transactions.executeWithoutResult(tx -> { // The first transaction holds its lock throughout this block.
                assertThat(attempts.reserve(UUID.randomUUID(), VERIFY_EMAIL)).isTrue(); // Reserve without committing yet.
                var competitor = worker.submit(() -> transactions.execute(other -> {
                    jdbc.execute("SET LOCAL lock_timeout = '250ms'"); // Limit only this competing transaction.
                    return attempts.reserve(UUID.randomUUID(), VERIFY_EMAIL); // A second connection must wait.
                }));
                assertThatThrownBy(() -> competitor.get(5, TimeUnit.SECONDS)).rootCause()
                        .isInstanceOfSatisfying(SQLException.class, error ->
                                assertThat(error.getSQLState()).isEqualTo("55P03")); // PostgreSQL lock unavailable.
            }); // The winner commits here and releases its lock.
            Boolean admitted = transactions.execute(tx -> attempts.reserve(UUID.randomUUID(), VERIFY_EMAIL));
            assertThat(admitted).isFalse(); // A fresh count now sees the committed winner.
            assertThat(total()).isEqualTo(63); // Nobody spent the final slot twice.
        }
    }

    @Test
    void rollingWindowPrunesOldHistoryAndIncludesUncertainOutcomes() {
        seed(1, "VERIFY_EMAIL", 32); // Expired rows should leave the next calculation.
        seed(1889, "VERIFY_EMAIL", 2); // Older than today, still inside the rolling window.
        assertThat(mail.request(account(false), VERIFY_EMAIL, peer)).isTrue(); // Slot 1,890 is available.
        assertThat(mail.request(account(false), VERIFY_EMAIL, peer)).isFalse(); // Protect the final 810.
        seed(809, "RESET_PASSWORD", 1); // Most of the recovery capacity is already used.
        assertThat(mail.request(account(true), RESET_PASSWORD, peer)).isTrue(); // Slot 2,700 succeeds.
        assertThat(mail.request(account(true), RESET_PASSWORD, peer)).isFalse(); // No more attempts this month.
        assertThat(total()).isEqualTo(2700); // Pruning and the final count agree.
    }

    @Test
    void normalizedRecipientsAndConnectedPeersHaveIndependentCooldowns() {
        UUID first = account(false); // Two pending rows can represent the same unverified address.
        UUID duplicate = account(false);
        jdbc.update("UPDATE platform.users SET email = upper(?) WHERE id = ?", first + "@example.test", duplicate);
        assertThat(mail.request(first, VERIFY_EMAIL, peer)).isTrue(); // Admit the first attempt.
        assertThat(mail.request(duplicate, VERIFY_EMAIL, "192.0.2.5")).isFalse(); // Case and peer changes do not help.
        for (int used = 1; used < 10; used++) { // Spend the remaining nine requests from this peer.
            assertThat(mail.request(account(false), VERIFY_EMAIL, peer)).isTrue();
        }
        UUID next = account(false); // The eleventh distinct recipient is still eligible.
        assertThat(mail.request(next, VERIFY_EMAIL, peer)).isFalse(); // This peer reached ten per hour.
        assertThat(mail.request(next, VERIFY_EMAIL, "192.0.2.6")).isTrue(); // A different peer has capacity.
        assertThat(total()).isEqualTo(11); // Denials consumed no allowance.
    }

    @Test
    void rollbackPreventsDeliveryAndProviderCooldownSurvivesNewTransactions() {
        UUID owner = account(false); // An existing committed account.
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> mail.request(owner, VERIFY_EMAIL, peer)))
                .isInstanceOf(IllegalTransactionStateException.class); // Never submit while an outer transaction can fail.
        UUID id = UUID.randomUUID(); // Reuse this ID after rollback to prove the first insert vanished.
        transactions.executeWithoutResult(tx -> {
            assertThat(attempts.reserve(id, VERIFY_EMAIL)).isTrue(); // Reserve a slot.
            tokens.issue(owner, VERIFY_EMAIL); // Simulate the second half of preparation.
            tx.setRollbackOnly(); // Undo both operations instead of committing.
        });
        assertThat(total()).isZero(); // No stranded charge.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform.auth_tokens WHERE user_id = ?", Integer.class, owner))
                .isZero(); // No stranded token either.
        transactions.executeWithoutResult(tx -> assertThat(attempts.reserve(id, VERIFY_EMAIL)).isTrue());
        attempts.finish(id, new AccountMailSender.Receipt(AccountMailSender.Status.THROTTLED, 120)); // Simulate 429.
        assertThat(mail.request(owner, VERIFY_EMAIL, peer)).isFalse(); // A new transaction observes the pause.
        assertThat(total()).isOne(); // Only the original throttled submission was charged.
    }

    @Test
    void previewIsPrivateToExplicitNativeToolRequests() throws Exception {
        assertThat(mail.request(account(false), VERIFY_EMAIL, peer)).isTrue(); // Populate the local preview.
        String host = "127.0.0.1:8081"; // Direct loopback port, outside the public API.
        mvc.perform(get("/dev/mail").header("Host", host).header("X-Local-Inbox", "preview"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(latest().text()))); // Explicit tool read.
        mvc.perform(get("/dev/mail").header("Host", host)).andExpect(status().isForbidden()); // Missing intent.
        mvc.perform(get("/dev/mail").header("Host", host).header("X-Local-Inbox", "preview")
                .header("Origin", "http://127.0.0.1:4200")).andExpect(status().isForbidden()); // Browser.
        mvc.perform(get("/dev/mail").header("Host", "127.0.0.1:4200").header("X-Local-Inbox", "preview"))
                .andExpect(status().isForbidden()); // Even a trusted frontend host cannot proxy this route.
        mvc.perform(get("/dev/mail").header("Host", host).header("X-Local-Inbox", "preview")
                .with(request -> {
                    request.setRemoteAddr("192.0.2.8"); // Simulate a remote client spoofing Host.
                    return request;
                })).andExpect(status().isForbidden()); // Real socket peer check wins.
    }

    private AccountMailSender.Message latest() {
        return inbox.messages().getLast(); // The newest preview belongs to the most recent admitted request.
    }

    private UUID account(boolean active) {
        UUID id = UUID.randomUUID(); // Make synthetic addresses unique even across repeated runs.
        owners.add(id); // Remember the ID before creating dependent data.
        jdbc.update("INSERT INTO platform.users(id, email) VALUES (?, ?)", id, id + "@example.test");
        if (active) { // Provide a storage fixture only. No login or hashing is attempted here.
            jdbc.update("""
                    UPDATE platform.users SET status = 'ACTIVE', email_verified_at = now(),
                        password_hash = '$argon2id$fixture' WHERE id = ?
                    """, id);
        }
        return id; // Pass the owner ID into the service as a real caller would.
    }

    private void seed(int count, String purpose, int daysAgo) {
        // PostgreSQL generates a bounded set of synthetic failed attempts in a single statement.
        jdbc.update("""
                INSERT INTO platform.account_mail_attempts(request_id, purpose, attempted_at, status)
                SELECT gen_random_uuid(), ?, statement_timestamp() - ? * interval '24 hours', 'UNKNOWN'
                FROM generate_series(1, ?)
                """, purpose, daysAgo, count);
    }

    private int total() {
        return jdbc.queryForObject("SELECT count(*) FROM platform.account_mail_attempts", Integer.class);
    }

    @AfterEach // PostgresIntegrationTest targets only the dedicated test database or a disposable container.
    void cleanup() {
        for (UUID id : owners) jdbc.update("DELETE FROM platform.users WHERE id = ?", id); // Cascades to tokens.
        if (ownsBudget) jdbc.update("DELETE FROM platform.account_mail_attempts"); // Remove only this test's history.
    }
}
