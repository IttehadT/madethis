/*
 * These tests put real PostgreSQL constraints under pressure.
 * Start with one test and read its fixture, action and assertions in order.
 * The two UUID fields identify only this example's synthetic accounts.
 * Each ? inside SQL receives its value from a later Java argument.
 * The concurrency helpers at the bottom use two separate database transactions.
 * A barrier releases both at once. Neither worker gets to choose the winner.
 * Cleanup removes the test owners and their dependent data even after a failed assertion.
 */
package org.madethis.platform.auth; // This package can exercise the internal token service directly.

import static org.assertj.core.api.Assertions.assertThat; // Compare actual results with expectations.
import static org.assertj.core.api.Assertions.assertThatThrownBy; // Observe a failure raised by a deferred action.
import static org.madethis.platform.auth.AccountTokens.Purpose.RESET_PASSWORD; // Import the reset enum constant for short test calls.
// Verification is a distinct purpose even for the same user.
import static org.madethis.platform.auth.AccountTokens.Purpose.VERIFY_EMAIL;

import java.nio.charset.StandardCharsets; // Use the same byte encoding as the service.
import java.security.MessageDigest; // Compute an independent expected token digest.
import java.util.List; // Return both race outcomes in a list.
import java.util.UUID; // Create independent database IDs for every test.
import java.util.concurrent.Callable; // A task that returns a value after running on another thread.
import java.util.concurrent.CyclicBarrier; // Hold both transactions until they are ready together.
import java.util.concurrent.Executors; // Create worker threads for the race.
import java.util.concurrent.TimeUnit; // Make timeout units explicit.
import java.util.function.Supplier; // A Supplier produces a result only when get() is called.

import org.junit.jupiter.api.AfterEach; // JUnit cleanup runs even when an assertion fails.
import org.junit.jupiter.api.Test; // Marks individual test scenarios.
import org.madethis.platform.PostgresIntegrationTest; // Inherit an isolated PostgreSQL installation.
import org.springframework.beans.factory.annotation.Autowired; // Inject the running application objects.
import org.springframework.dao.DataIntegrityViolationException; // Spring's exception for a failed database constraint.
import org.springframework.dao.DuplicateKeyException; // More specific exception for conflicting unique keys.
import org.springframework.jdbc.core.JdbcTemplate; // Executes parameterized SQL on the test database.
import org.springframework.transaction.IllegalTransactionStateException; // Thrown when required transaction context is absent.
import org.springframework.transaction.PlatformTransactionManager; // Coordinates connection commit and rollback.
import org.springframework.transaction.support.TransactionTemplate; // Wraps a lambda inside a real transaction.

/** Real commits matter here. A test-wide rollback would hide the fixtures from the competing connections. */
class IdentityStorageTest extends PostgresIntegrationTest { // extends reuses the test setup without copying it.
    @Autowired JdbcTemplate jdbc; // Create fixtures and inspect their stored values.
    @Autowired PlatformTransactionManager transactions; // Each worker needs its own transaction.
    @Autowired AccountTokens tokens; // Use the real application service for link checks.

    private final UUID first = UUID.randomUUID(); // Allocate an unpredictable fixture key.
    private final UUID second = UUID.randomUUID(); // A second ID lets two accounts contend for one value.

    @AfterEach // Run cleanup after each example.
    void removeOnlyThisTestsAccounts() { // Only this test's owners belong to this cleanup.
        // Each ? takes the next parameter. Foreign keys remove related private data.
        jdbc.update("DELETE FROM platform.users WHERE id IN (?, ?)", first, second);
    }

    @Test // JUnit runs the following method with fresh fixture IDs.
    // Exercise the partial unique index with two independent inserts.
    void simultaneousVerifiedInsertsHaveOneOwnerEvenWithDifferentCase() throws Exception {
        String address = first + "@example.test"; // Use a synthetic address unique to this test.
        var results = race( // Pass two deferred actions to the helper below.
                () -> insertVerified(first, address), // First worker uses lowercase.
                () -> insertVerified(second, first + "@EXAMPLE.TEST")); // Second worker changes only the case and owner ID.

        assertThat(results).containsExactlyInAnyOrder(true, false); // Exactly one succeeds. Either thread can win.
        // Count rows by normalized email, restricting the count to verified addresses.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM platform.users
                WHERE email_normalized = ? AND email_verified_at IS NOT NULL
                """, Integer.class, address)).isOne(); // Bind the lowercase address and expect one stored match.
    }

    @Test // JUnit runs the following method with fresh fixture IDs.
    void pendingMailDoesNotReserveAnAddressAndCannotDisplaceItsOwner() { // An unconfirmed signup cannot reserve an email.
        String local = "Mai+" + first; // Retain a plus tag and mixed-case local part.
        pending(first, local + "@example.test"); // Insert a row with no verification timestamp.
        // A different account may verify that same comparison key.
        assertThat(insertVerified(second, "mai+" + first + "@example.test")).isTrue();

        // The loser keeps its pending status. A collision must never attach it to the winner.
        // Attempt to promote the pending row by changing both fields together.
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE platform.users SET email_verified_at = now(), status = 'ACTIVE' WHERE id = ?
                """, first)).isInstanceOf(DuplicateKeyException.class); // The unique index must reject this UPDATE.
        // Read back the original account by its own key.
        assertThat(jdbc.queryForObject("SELECT status FROM platform.users WHERE id = ?", String.class, first))
                .isEqualTo("PENDING"); // A rejected statement must leave the pending account unchanged.
    }

    @Test // JUnit runs the following method with fresh fixture IDs.
    void twoAccountsCannotAcquireTheSameProviderSubject() throws Exception { // Two account rows compete for one external login.
        insertVerified(first, first + "@example.test"); // Prepare an existing owner.
        insertVerified(second, second + "@example.test"); // Use a distinct email for the other owner.
        String subject = "Account-" + first; // Treat this provider identifier as opaque text.
        // Both workers submit the identical provider and subject.
        var results = race(() -> link(first, "issuer-a", subject), () -> link(second, "issuer-a", subject));
        assertThat(results).containsExactlyInAnyOrder(true, false); // Only one primary key can be committed.

        // Subject identifiers are opaque and local to an issuer. Neither is an email matching rule.
        assertThat(link(first, "issuer-b", subject)).isTrue(); // The second issuer can independently use the same subject.
        // Changing subject case creates a distinct opaque identifier.
        assertThat(link(second, "issuer-a", "account-" + first)).isTrue();
        assertThatThrownBy(() -> link(UUID.randomUUID(), "issuer-c", subject)) // This generated owner has no matching users row.
                .isInstanceOf(DataIntegrityViolationException.class); // The foreign key must reject an orphan.
    }

    @Test // JUnit runs the following method with fresh fixture IDs.
    // Try assignments that ordinary account creation must never permit.
    void pendingAccountsStartWithoutPrivilegesAndCannotBecomeActiveWithoutProof() {
        pending(first, first + "@example.test"); // Use the database defaults for this owner.
        // Count elevated roles for this account only.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform.user_roles WHERE user_id = ?",
                Integer.class, first)).isZero(); // A pending user begins without privileges.
        // Attempt activation without setting email_verified_at.
        assertThatThrownBy(() -> jdbc.update("UPDATE platform.users SET status = 'ACTIVE' WHERE id = ?", first))
                .isInstanceOf(DataIntegrityViolationException.class); // The verification constraint must block that shortcut.
        // Try an unsupported role name.
        assertThatThrownBy(() -> jdbc.update("INSERT INTO platform.user_roles(user_id, role) VALUES (?, 'ROOT')",
                first)).isInstanceOf(DataIntegrityViolationException.class); // The allowed role constraint must reject it.
        assertThatThrownBy(() -> pending(second, "trailing@example.test ")) // Pass an untrimmed email into the storage layer.
                .isInstanceOf(DataIntegrityViolationException.class); // Spaces violate the stored comparison policy.
        // Try a value without the password encoder prefix.
        assertThatThrownBy(() -> jdbc.update("UPDATE platform.users SET password_hash = 'plain' WHERE id = ?", first))
                // The storage check is a guard. The signup service still has to hash passwords.
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test // JUnit runs the following method with fresh fixture IDs.
    // Distinguish suspension from final account removal.
    void suspensionRetainsOwnershipAndFinalDeletionRemovesPrivateDependencies() {
        String address = first + "@example.test"; // Create one address both users will try to own.
        insertVerified(first, address); // Give the first account verified ownership.
        link(first, "issuer-a", first.toString()); // Attach an external identity so deletion can be tested.
        // The isolated database owner can simulate a bootstrap grant. There is no application grant path.
        // Insert the only permitted privileged role as the test database owner.
        jdbc.update("INSERT INTO platform.user_roles(user_id, role) VALUES (?, 'ADMIN')", first);
        // Create a dependent token in its required transaction.
        new TransactionTemplate(transactions).executeWithoutResult(status -> tokens.issue(first, RESET_PASSWORD));
        // Suspend the user without clearing the ownership timestamp.
        jdbc.update("UPDATE platform.users SET status = 'SUSPENDED' WHERE id = ?", first);
        // Another signup must still lose the uniqueness race.
        assertThatThrownBy(() -> insertVerified(second, address)).isInstanceOf(DuplicateKeyException.class);

        // Delete the synthetic parent to trigger the foreign-key cascades.
        jdbc.update("DELETE FROM platform.users WHERE id = ?", first);
        // Add the remaining role, provider and token counts. Each inner SELECT checks one table.
        // Each subquery receives the same owner ID. Their sum must be zero.
        assertThat(jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM platform.user_roles WHERE user_id = ?)
                     + (SELECT count(*) FROM platform.auth_identities WHERE user_id = ?)
                     + (SELECT count(*) FROM platform.auth_tokens WHERE user_id = ?)
                """, Integer.class, first, first, first)).isZero();
    }

    @Test // JUnit runs the following method with fresh fixture IDs.
    // Check digest storage, purpose binding and atomic use.
    void verificationStoresOnlyADigestAndOneConcurrentUseSucceeds() throws Exception {
        pending(first, first + "@example.test"); // A new pending account can be sent a verification link.
        var tx = new TransactionTemplate(transactions); // The template opens and closes a transaction for each callback.
        String secret = tx.execute(status -> tokens.issue(first, VERIFY_EMAIL)); // Return the link secret only to this test.
        // Independently calculate the digest expected in the table.
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        // Count a row only if the digest, owner and exact 24-hour lifetime all match.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM platform.auth_tokens
                WHERE user_id = ? AND token_hash = ? AND expires_at - created_at = interval '24 hours'
                """, Integer.class, first, hash)).isOne(); // Both placeholders must match the fixture.

        // Wrong-purpose attempts leave the original link usable.
        // A reset operation cannot redeem an email confirmation.
        tx.executeWithoutResult(status -> assertThat(tokens.consume(secret, RESET_PASSWORD)).isEmpty());
        // A deferred click succeeds only for the intended owner.
        Supplier<Boolean> redeem = () -> tokens.consume(secret, VERIFY_EMAIL).filter(first::equals).isPresent();
        assertThat(race(redeem, redeem)).containsExactlyInAnyOrder(true, false); // Two simultaneous clicks produce one success.
        // A later replay has no remaining proof.
        tx.executeWithoutResult(status -> assertThat(tokens.consume(secret, VERIFY_EMAIL)).isEmpty());
    }

    @Test // JUnit runs the following method with fresh fixture IDs.
    void expiredResetFailsWithoutWaitingForARealTimeout() { // Exercise expiry without making the test wait 30 minutes.
        insertVerified(first, first + "@example.test"); // Prepare the owner of the reset link.
        var tx = new TransactionTemplate(transactions); // Use the same real transaction manager as the service.
        String secret = tx.execute(status -> tokens.issue(first, RESET_PASSWORD)); // Issue an actual password reset secret.
        // Move only this test's row back in time, keeping the real duration invariant.
        // UPDATE shifts creation and expiry back equally. WHERE selects this user's expected duration.
        assertThat(jdbc.update("""
                UPDATE platform.auth_tokens
                SET created_at = created_at - interval '1 hour', expires_at = expires_at - interval '1 hour'
                WHERE user_id = ? AND expires_at - created_at = interval '30 minutes'
                """, first)).isOne(); // Exactly one row with a 30-minute lifetime should have moved.
        tx.executeWithoutResult(status -> { // Run all invalid attempts within a transaction.
            assertThat(tokens.consume(secret, RESET_PASSWORD)).isEmpty(); // The real secret now has a deadline in the past.
            assertThat(tokens.consume(null, RESET_PASSWORD)).isEmpty(); // A missing secret should be harmless.
            // Oversized input should be rejected before database work.
            assertThat(tokens.consume("x".repeat(5000), RESET_PASSWORD)).isEmpty();
        });
    }

    @Test // JUnit runs the following method with fresh fixture IDs.
    void failedAccountChangeRollsBackConsumption() { // Consumption must be part of a larger account change.
        insertVerified(first, first + "@example.test"); // Prepare a verified account.
        var tx = new TransactionTemplate(transactions); // Group the next statements inside explicit transaction callbacks.
        String secret = tx.execute(status -> tokens.issue(first, RESET_PASSWORD)); // Create a fresh link and commit it.
        assertThatThrownBy(() -> tokens.consume(secret, RESET_PASSWORD)) // Call outside a transaction to demonstrate MANDATORY.
                .isInstanceOf(IllegalTransactionStateException.class); // Spring must reject the call before executing SQL.
        tx.executeWithoutResult(status -> { // Simulate an account update that fails after checking proof.
            assertThat(tokens.consume(secret, RESET_PASSWORD)).contains(first); // Inside this transaction the link initially works.
            status.setRollbackOnly(); // Tell Spring to undo all writes on return.
        });
        // A fresh transaction can still redeem the link after rollback.
        tx.executeWithoutResult(status -> assertThat(tokens.consume(secret, RESET_PASSWORD)).contains(first));
    }

    @Test // JUnit runs the following method with fresh fixture IDs.
    void storageRejectsBadDigestsAndOverlongResetLifetimes() { // Bypass the service only in tests to verify database safeguards.
        insertVerified(first, first + "@example.test"); // Use an existing account so the foreign key is valid.
        // This text block inserts an owner, digest and lifetime using three bound values.
        String insert = """
                INSERT INTO platform.auth_tokens (user_id, purpose, token_hash, expires_at)
                VALUES (?, 'RESET_PASSWORD', ?, statement_timestamp() + ? * interval '1 minute')
                """;
        assertThatThrownBy(() -> jdbc.update(insert, first, new byte[31], 30)) // Use one byte less than the required digest length.
                .isInstanceOf(DataIntegrityViolationException.class); // A valid deadline cannot rescue a bad hash.
        // Use the correct size but exceed the 30-minute maximum.
        assertThatThrownBy(() -> jdbc.update(insert, first, new byte[32], 31))
                .isInstanceOf(DataIntegrityViolationException.class); // PostgreSQL must reject an overlong reset.
    }

    private void pending(UUID id, String email) { // A fixture helper with no return value.
        // Omit status and proof to use the pending defaults.
        jdbc.update("INSERT INTO platform.users(id, email) VALUES (?, ?)", id, email);
    }

    private boolean insertVerified(UUID id, String email) { // A boolean reports whether a single insert succeeded.
        // Supply ID and email. PostgreSQL fills in the verification time and active state.
        return jdbc.update("""
                INSERT INTO platform.users(id, email, email_verified_at, status)
                VALUES (?, ?, now(), 'ACTIVE')
                """, id, email) == 1; // == tests whether exactly one row changed.
    }

    private boolean link(UUID id, String provider, String subject) { // Link a provider's identifier to one existing user.
        // Bind all three fields. The provider and subject form the primary key.
        return jdbc.update("""
                INSERT INTO platform.auth_identities(user_id, provider, subject) VALUES (?, ?, ?)
                """, id, provider, subject) == 1; // The return value reports whether exactly one row was inserted.
    }

    /** Open two independent transactions before releasing either write. A timeout fails the test. */
    // The generic list holds one Boolean result per delayed action.
    private List<Boolean> race(Supplier<Boolean> left, Supplier<Boolean> right) throws Exception {
        var ready = new CyclicBarrier(2); // A barrier needs both workers before either can proceed.
        try (var workers = Executors.newFixedThreadPool(2)) { // try closes the thread pool even if the test fails.
            var a = workers.submit(contender(ready, left)); // submit schedules work and returns a future result.
            var b = workers.submit(contender(ready, right)); // The second worker shares only the starting barrier.
            // Wait a bounded time for each future. A timeout fails the test.
            return List.of(a.get(12, TimeUnit.SECONDS), b.get(12, TimeUnit.SECONDS));
        }
    }

    // A Callable is a task with a result, here a true or false outcome.
    private Callable<Boolean> contender(CyclicBarrier ready, Supplier<Boolean> action) {
        return () -> { // The outer lambda is executed later on the worker thread.
            try { // Catch duplicate keys after Spring unwinds the transaction.
                // Each worker enters a separate database transaction.
                return new TransactionTemplate(transactions).execute(status -> {
                    try { // An interrupted or stalled barrier must fail this test.
                        ready.await(5, TimeUnit.SECONDS); // Wait up to five seconds for the other connection.
                    } catch (Exception failure) { // Turn synchronization failures into visible assertion failures.
                        // Preserve the original exception as the cause.
                        throw new AssertionError("Both transactions must reach the start line", failure);
                    }
                    return action.get(); // get() finally runs the supplied database action.
                });
            } catch (DuplicateKeyException collision) { // Only a uniqueness conflict represents the expected losing insert.
                // Catch outside the transaction so Spring has rolled back the rejected insert.
                return false; // The losing worker reports false after rollback.
            }
        };
    }
}
