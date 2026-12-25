/*
 * Manage revocable permissions separately from the secret session cookie.
 * A UUID in this table can identify a session for removal, never for sign-in.
 * Every single-grant operation checks both the grant and its account.
 * Only an ACTIVE account can renew the idle timer or read private data.
 * Login holds the user row lock before adding a grant to enforce the device cap.
 * Password reset removes all grants in the same transaction as the new password.
 * Older grants become unusable even if a browser still holds a valid cookie.
 */
package org.madethis.platform.auth; // Private to the account workflows.

import java.util.UUID; // Opaque account and grant identifiers.
import org.springframework.jdbc.core.simple.JdbcClient; // Named SQL parameters.
import org.springframework.stereotype.Repository; // Spring supplies transaction-aware database access.

@Repository
class AccessRepository {
    private final JdbcClient db; // Joins an existing service transaction.

    AccessRepository(JdbcClient db) {
        this.db = db; // Keep SQL out of the security filter.
    }

    UUID open(UUID owner, String method) {
        // Retain nine recent live browser sessions before adding this tenth one.
        db.sql("""
                DELETE FROM platform.access_grants WHERE user_id=:owner AND kind='BROWSER'
                AND id NOT IN (SELECT id FROM platform.access_grants WHERE user_id=:owner AND kind='BROWSER'
                    AND expires_at>statement_timestamp() AND last_seen>statement_timestamp()-interval '30 minutes'
                    ORDER BY last_seen DESC,id LIMIT 9)
                """).param("owner", owner).update();
        return db.sql("""
                INSERT INTO platform.access_grants(user_id,kind,method) VALUES(:owner,'BROWSER',:method) RETURNING id
                """).param("owner", owner).param("method", method).query(UUID.class).single();
    }

    boolean touch(AccountSessions.Member member) {
        // A deleted, idle, suspended or absolutely expired session can never refresh itself.
        return db.sql("""
                UPDATE platform.access_grants g SET last_seen=statement_timestamp()
                FROM platform.users u WHERE g.id=:id AND g.user_id=:owner AND g.kind='BROWSER'
                AND u.id=g.user_id AND u.status='ACTIVE' AND g.expires_at>statement_timestamp()
                AND g.last_seen>statement_timestamp()-interval '30 minutes'
                """).param("id", member.grant()).param("owner", member.owner()).update() == 1;
    }

    boolean remove(UUID owner, UUID grant) {
        return db.sql("DELETE FROM platform.access_grants WHERE id=:id AND user_id=:owner")
                .param("id", grant).param("owner", owner).update() == 1; // Reject cross-account removal.
    }

    void revokeAll(UUID owner) {
        db.sql("DELETE FROM platform.access_grants WHERE user_id=:owner")
                .param("owner", owner).update(); // Includes all browser and future MCP permissions.
    }
}
