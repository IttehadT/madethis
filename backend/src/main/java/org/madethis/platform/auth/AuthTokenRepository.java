/*
 * This file connects the account token service to PostgreSQL.
 * The service chooses a purpose and lifetime. This repository binds them as SQL parameters.
 * A colon in the SQL introduces a named parameter such as :owner.
 * JDBC sends the query and parameter values separately.
 * The INSERT stores only the digest and a deadline calculated by the database.
 * The UPDATE consumes the matching row and returns the owner's ID in one statement.
 * Read the line notes above each text block as part of the SQL lesson.
 */
package org.madethis.platform.auth; // Package access places this helper beside AccountTokens.

import java.time.Duration; // The lifetime arrives as an amount of time.
import java.util.Optional; // A missing match is a normal result of redemption.
import java.util.UUID; // Java's type for the owner key in PostgreSQL.

import org.springframework.jdbc.core.simple.JdbcClient; // Spring's typed API for SQL statements and parameters.
import org.springframework.stereotype.Repository; // Marks the persistence component for discovery.

/** PostgreSQL owns the clock and serializes competing requests for one digest. */
@Repository // Spring can translate database failures into its data access exceptions.
class AuthTokenRepository { // This class is accessible to the auth package.
    private final JdbcClient jdbc; // final fixes this dependency after construction.

    AuthTokenRepository(JdbcClient jdbc) { // The constructor receives a client from Spring.
        this.jdbc = jdbc; // Store the client for later statements.
    }

    void change(AccountSessions.Member member, String email, byte[] hash) {
        // Replacing a pending change atomically invalidates the previous address and proof.
        jdbc.sql("""
                INSERT INTO platform.pending_email_changes(user_id,grant_id,email,token_hash)
                VALUES(:owner,:grant,:email,:hash)
                ON CONFLICT(user_id) DO UPDATE SET grant_id=excluded.grant_id,email=excluded.email,
                    token_hash=excluded.token_hash,created_at=excluded.created_at,expires_at=excluded.expires_at
                """).param("owner", member.owner()).param("grant", member.grant())
                .param("email", email).param("hash", hash).update();
    }

    Optional<String> redeemChange(AccountSessions.Member member, byte[] hash) {
        // DELETE RETURNING gives exactly one winner and rolls back if the email is already owned.
        return jdbc.sql("""
                DELETE FROM platform.pending_email_changes WHERE user_id=:owner AND grant_id=:grant
                AND token_hash=:hash AND expires_at>statement_timestamp() RETURNING email
                """).param("owner", member.owner()).param("grant", member.grant()).param("hash", hash)
                .query(String.class).optional();
    }

    /** Use the same statement timestamp as the created_at default, even in a long transaction. */
    // void means callers expect success or an exception.
    void insert(UUID owner, AccountTokens.Purpose purpose, byte[] digest, Duration lifetime) {
        // Triple quotes open a multi-line Java string. INSERT lists four destination columns.
        // VALUES binds their contents in order. Add the lifetime to the database statement time.
        // The closing quotes end the string. Following calls fill each colon-prefixed parameter.
        jdbc.sql("""
                INSERT INTO platform.auth_tokens (user_id, purpose, token_hash, expires_at)
                VALUES (:owner, :purpose, :hash, statement_timestamp() + :seconds * interval '1 second')
                """)
                .param("owner", owner) // Bind the account ID to :owner.
                .param("purpose", purpose.name()) // name() reads the enum spelling used in the database constraint.
                .param("hash", digest) // The digest is a byte array bound to a bytea column.
                .param("seconds", lifetime.toSeconds()) // Use seconds so the interval multiplication has a clear unit.
                .update(); // Execute the INSERT in the caller's transaction.
    }

    /**
     * A separate read followed by an unconditional write could accept two requests.
     * After a competing commit PostgreSQL checks consumed_at again. Only the winner
     * receives a user ID. Expiry is measured when this redemption statement begins.
     */
    // An invalid or already used link returns an empty Optional.
    Optional<UUID> consume(byte[] digest, AccountTokens.Purpose purpose) {
        // Lock the owner first. Two different links for one account must serialize before either
        // can delete the other proof, or both transactions could wait for each other's token lock.
        // UPDATE selects the table. SET marks the instant of redemption.
        // WHERE matches the digest and purpose. Both AND conditions must remain true.
        // IS NULL means unused. A deadline equal to now has already expired.
        // RETURNING exposes the stored owner only for a row we actually changed.
        return jdbc.sql("""
                WITH owner_lock AS MATERIALIZED (
                    SELECT u.id FROM platform.users u JOIN platform.auth_tokens t ON t.user_id=u.id
                    WHERE t.token_hash=:hash AND t.purpose=:purpose FOR UPDATE OF u
                )
                UPDATE platform.auth_tokens
                   SET consumed_at = statement_timestamp()
                 WHERE token_hash = :hash AND purpose = :purpose AND user_id IN (SELECT id FROM owner_lock)
                   AND consumed_at IS NULL AND expires_at > statement_timestamp()
                RETURNING user_id
                """)
                .param("hash", digest) // Look up the stored fingerprint of this exact link.
                .param("purpose", purpose.name()) // The caller specifies which action is being performed.
                .query(UUID.class) // Ask JDBC to decode the one returned column as a UUID.
                .optional(); // Accept zero or one row. Multiple results would signal a broken invariant.
    }
}
