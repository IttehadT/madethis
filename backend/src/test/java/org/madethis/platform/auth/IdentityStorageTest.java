package org.madethis.platform.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.madethis.platform.auth.AccountTokens.Purpose.RESET_PASSWORD;
import static org.madethis.platform.auth.AccountTokens.Purpose.VERIFY_EMAIL;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.madethis.platform.PostgresIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real commits matter here. A test-wide rollback would hide the fixtures from the competing connections. */
class IdentityStorageTest extends PostgresIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired AccountTokens tokens;

    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    @AfterEach
    void removeOnlyThisTestsAccounts() {
        jdbc.update("DELETE FROM platform.users WHERE id IN (?, ?)", first, second);
    }

    @Test
    void simultaneousVerifiedInsertsHaveOneOwnerEvenWithDifferentCase() throws Exception {
        String address = first + "@example.test";
        var results = race(
                () -> insertVerified(first, address),
                () -> insertVerified(second, first + "@EXAMPLE.TEST"));

        assertThat(results).containsExactlyInAnyOrder(true, false);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM platform.users
                WHERE email_normalized = ? AND email_verified_at IS NOT NULL
                """, Integer.class, address)).isOne();
    }

    @Test
    void pendingMailDoesNotReserveAnAddressAndCannotDisplaceItsOwner() {
        String local = "Mai+" + first;
        pending(first, local + "@example.test");
        assertThat(insertVerified(second, "mai+" + first + "@example.test")).isTrue();

        // The loser keeps its pending status. A collision must never attach it to the winner.
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE platform.users SET email_verified_at = now(), status = 'ACTIVE' WHERE id = ?
                """, first)).isInstanceOf(DuplicateKeyException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM platform.users WHERE id = ?", String.class, first))
                .isEqualTo("PENDING");
    }

    @Test
    void twoAccountsCannotAcquireTheSameProviderSubject() throws Exception {
        insertVerified(first, first + "@example.test");
        insertVerified(second, second + "@example.test");
        String subject = "Account-" + first;
        var results = race(() -> link(first, "issuer-a", subject), () -> link(second, "issuer-a", subject));
        assertThat(results).containsExactlyInAnyOrder(true, false);

        // Subject identifiers are opaque and local to an issuer. Neither is an email matching rule.
        assertThat(link(first, "issuer-b", subject)).isTrue();
        assertThat(link(second, "issuer-a", "account-" + first)).isTrue();
        assertThatThrownBy(() -> link(UUID.randomUUID(), "issuer-c", subject))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void pendingAccountsStartWithoutPrivilegesAndCannotBecomeActiveWithoutProof() {
        pending(first, first + "@example.test");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM platform.user_roles WHERE user_id = ?",
                Integer.class, first)).isZero();
        assertThatThrownBy(() -> jdbc.update("UPDATE platform.users SET status = 'ACTIVE' WHERE id = ?", first))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO platform.user_roles(user_id, role) VALUES (?, 'ROOT')",
                first)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> pending(second, "trailing@example.test "))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE platform.users SET password_hash = 'plain' WHERE id = ?", first))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void suspensionRetainsOwnershipAndFinalDeletionRemovesPrivateDependencies() {
        String address = first + "@example.test";
        insertVerified(first, address);
        link(first, "issuer-a", first.toString());
        // The isolated database owner can simulate a bootstrap grant. There is no application grant path.
        jdbc.update("INSERT INTO platform.user_roles(user_id, role) VALUES (?, 'ADMIN')", first);
        new TransactionTemplate(transactions).executeWithoutResult(status -> tokens.issue(first, RESET_PASSWORD));
        jdbc.update("UPDATE platform.users SET status = 'SUSPENDED' WHERE id = ?", first);
        assertThatThrownBy(() -> insertVerified(second, address)).isInstanceOf(DuplicateKeyException.class);

        jdbc.update("DELETE FROM platform.users WHERE id = ?", first);
        assertThat(jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM platform.user_roles WHERE user_id = ?)
                     + (SELECT count(*) FROM platform.auth_identities WHERE user_id = ?)
                     + (SELECT count(*) FROM platform.auth_tokens WHERE user_id = ?)
                """, Integer.class, first, first, first)).isZero();
    }

    @Test
    void verificationStoresOnlyADigestAndOneConcurrentUseSucceeds() throws Exception {
        pending(first, first + "@example.test");
        var tx = new TransactionTemplate(transactions);
        String secret = tx.execute(status -> tokens.issue(first, VERIFY_EMAIL));
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM platform.auth_tokens
                WHERE user_id = ? AND token_hash = ? AND expires_at - created_at = interval '24 hours'
                """, Integer.class, first, hash)).isOne();

        // Wrong-purpose attempts leave the original link usable.
        tx.executeWithoutResult(status -> assertThat(tokens.consume(secret, RESET_PASSWORD)).isEmpty());
        Supplier<Boolean> redeem = () -> tokens.consume(secret, VERIFY_EMAIL).filter(first::equals).isPresent();
        assertThat(race(redeem, redeem)).containsExactlyInAnyOrder(true, false);
        tx.executeWithoutResult(status -> assertThat(tokens.consume(secret, VERIFY_EMAIL)).isEmpty());
    }

    @Test
    void expiredResetFailsWithoutWaitingForARealTimeout() {
        insertVerified(first, first + "@example.test");
        var tx = new TransactionTemplate(transactions);
        String secret = tx.execute(status -> tokens.issue(first, RESET_PASSWORD));
        // Move only this test's row back in time, keeping the real duration invariant.
        assertThat(jdbc.update("""
                UPDATE platform.auth_tokens
                SET created_at = created_at - interval '1 hour', expires_at = expires_at - interval '1 hour'
                WHERE user_id = ? AND expires_at - created_at = interval '30 minutes'
                """, first)).isOne();
        tx.executeWithoutResult(status -> {
            assertThat(tokens.consume(secret, RESET_PASSWORD)).isEmpty();
            assertThat(tokens.consume(null, RESET_PASSWORD)).isEmpty();
            assertThat(tokens.consume("x".repeat(5000), RESET_PASSWORD)).isEmpty();
        });
    }

    @Test
    void failedAccountChangeRollsBackConsumption() {
        insertVerified(first, first + "@example.test");
        var tx = new TransactionTemplate(transactions);
        String secret = tx.execute(status -> tokens.issue(first, RESET_PASSWORD));
        assertThatThrownBy(() -> tokens.consume(secret, RESET_PASSWORD))
                .isInstanceOf(IllegalTransactionStateException.class);
        tx.executeWithoutResult(status -> {
            assertThat(tokens.consume(secret, RESET_PASSWORD)).contains(first);
            status.setRollbackOnly();
        });
        tx.executeWithoutResult(status -> assertThat(tokens.consume(secret, RESET_PASSWORD)).contains(first));
    }

    @Test
    void storageRejectsBadDigestsAndOverlongResetLifetimes() {
        insertVerified(first, first + "@example.test");
        String insert = """
                INSERT INTO platform.auth_tokens (user_id, purpose, token_hash, expires_at)
                VALUES (?, 'RESET_PASSWORD', ?, statement_timestamp() + ? * interval '1 minute')
                """;
        assertThatThrownBy(() -> jdbc.update(insert, first, new byte[31], 30))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, first, new byte[32], 31))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private void pending(UUID id, String email) {
        jdbc.update("INSERT INTO platform.users(id, email) VALUES (?, ?)", id, email);
    }

    private boolean insertVerified(UUID id, String email) {
        return jdbc.update("""
                INSERT INTO platform.users(id, email, email_verified_at, status)
                VALUES (?, ?, now(), 'ACTIVE')
                """, id, email) == 1;
    }

    private boolean link(UUID id, String provider, String subject) {
        return jdbc.update("""
                INSERT INTO platform.auth_identities(user_id, provider, subject) VALUES (?, ?, ?)
                """, id, provider, subject) == 1;
    }

    /** Open two independent transactions before releasing either write. A timeout fails the test. */
    private List<Boolean> race(Supplier<Boolean> left, Supplier<Boolean> right) throws Exception {
        var ready = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(contender(ready, left));
            var b = workers.submit(contender(ready, right));
            return List.of(a.get(12, TimeUnit.SECONDS), b.get(12, TimeUnit.SECONDS));
        }
    }

    private Callable<Boolean> contender(CyclicBarrier ready, Supplier<Boolean> action) {
        return () -> {
            try {
                return new TransactionTemplate(transactions).execute(status -> {
                    try {
                        ready.await(5, TimeUnit.SECONDS);
                    } catch (Exception failure) {
                        throw new AssertionError("Both transactions must reach the start line", failure);
                    }
                    return action.get();
                });
            } catch (DuplicateKeyException collision) {
                // Catch outside the transaction so Spring has rolled back the rejected insert.
                return false;
            }
        };
    }
}
