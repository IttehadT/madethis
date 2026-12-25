/*
 * This repository owns the SQL for choosing a recipient and charging an attempt.
 * Spring reuses the transaction opened by AccountMailService for the first two steps.
 * One lock prevents competing writers from spending the same remaining allowance.
 * PostgreSQL counts both successful and unsuccessful submissions, including unfinished ones.
 * The short window resets at midnight UTC. The long window covers any 31-day billing month.
 * Verification has a smaller allowance so people can still recover existing accounts.
 * After the transaction commits, a separate update records what the sender observed.
 */
package org.madethis.platform.auth; // The repository is internal to the identity feature.

import java.util.Optional; // An empty result represents a missing or ineligible account.
import java.util.UUID; // Both request IDs and account IDs use this type.

import org.springframework.jdbc.core.JdbcTemplate; // Binds query parameters and uses the transaction's connection.
import org.springframework.stereotype.Repository; // Spring creates and injects the persistence component.
import org.springframework.transaction.annotation.Propagation; // MANDATORY requires an existing transaction.
import org.springframework.transaction.annotation.Transactional; // Spring enforces the transaction rule on calls.

@Repository // Keep SQL and its locks behind one feature-specific API.
class AccountMailRepository {
    private final JdbcTemplate jdbc; // final keeps the same Spring-managed helper throughout the bean's life.

    AccountMailRepository(JdbcTemplate jdbc) { // Spring injects the helper through this constructor.
        this.jdbc = jdbc; // Save the constructor argument for all three operations.
    }

    /** Lock the user until the digest is written so the recipient cannot change during issuance. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> recipient(UUID owner, AccountTokens.Purpose purpose) {
        // The question marks are bound values. SQL checks state even if the caller has stale user data.
        return jdbc.queryForList("""
                SELECT email FROM platform.users
                WHERE id = ? AND (
                    (? = 'VERIFY_EMAIL' AND status = 'PENDING') OR
                    (? = 'RESET_PASSWORD' AND status = 'ACTIVE' AND password_hash IS NOT NULL)
                ) FOR UPDATE
                """, String.class, owner, purpose.name(), purpose.name())
                .stream().findFirst(); // A primary key matches at most one row.
    }

    /** Serialize this tiny shared allowance across connections. Never hold this lock over HTTP. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reserve(UUID requestId, AccountTokens.Purpose purpose) {
        // Two writers cannot both hold this lock. Readers can still inspect delivery outcomes.
        jdbc.execute("LOCK TABLE platform.account_mail_attempts IN SHARE ROW EXCLUSIVE MODE");
        // Under READ COMMITTED, statements after the wait see the previous writer's committed reservation.
        jdbc.update("""
                DELETE FROM platform.account_mail_attempts
                WHERE attempted_at <= statement_timestamp() - interval '744 hours'
                """); // 31 times 24 hours stays constant even across daylight-saving changes.
        // HAVING permits one insert only when every applicable count has room and the pause has ended.
        // FILTER counts the matching subset. Verification may consume 70% of either window.
        int rows = jdbc.update("""
                INSERT INTO platform.account_mail_attempts (request_id, purpose)
                SELECT ?, ? FROM platform.account_mail_attempts
                HAVING count(*) < 2700
                   AND count(*) FILTER (WHERE attempted_at >= date_trunc('day', statement_timestamp(), 'UTC')) < 90
                   AND coalesce(max(retry_at), '-infinity') <= statement_timestamp()
                   AND (? = 'RESET_PASSWORD' OR (
                       count(*) FILTER (WHERE purpose = 'VERIFY_EMAIL') < 1890
                       AND count(*) FILTER (WHERE purpose = 'VERIFY_EMAIL'
                           AND attempted_at >= date_trunc('day', statement_timestamp(), 'UTC')) < 63
                   ))
                """, requestId, purpose.name(), purpose.name()); // name() converts the enum to its SQL spelling.
        return rows == 1; // Zero means no reservation and therefore no token or email.
    }

    /** Complete an existing reservation once. A crash leaves the allowance charged. */
    public void finish(UUID requestId, AccountMailSender.Receipt receipt) {
        // NULLIF turns a zero delay into SQL NULL. A positive delay becomes an absolute timestamp.
        int rows = jdbc.update("""
                UPDATE platform.account_mail_attempts
                SET status = ?, retry_at = statement_timestamp() + NULLIF(?, 0) * interval '1 second'
                WHERE request_id = ? AND status = 'RESERVED'
                """, receipt.status().name(), receipt.pauseSeconds(), requestId);
        if (rows != 1) { // A missing or already finalized reservation signals a programming error.
            throw new IllegalStateException("Account mail reservation unavailable"); // No personal data in errors.
        }
    }
}
