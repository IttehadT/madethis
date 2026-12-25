/*
 * Keep SQL for the handle registry behind one feature boundary.
 * Spring supplies a JdbcClient linked to the current transaction.
 * Search only needs to know whether one matching record exists.
 * A unique index lets PostgreSQL stop at that record.
 * The query never reads an email address, account ID or profile.
 * A positive result can become stale immediately after this statement.
 * update: The claim write makes its own decision under database constraints.
 */
package org.madethis.platform.claim; // Package access keeps SQL behind the service.

import java.util.UUID; // Internal owner identifier from the authenticated request.
import org.springframework.jdbc.core.simple.JdbcClient; // Bind named parameters as data.
import org.springframework.stereotype.Repository; // Register the persistence component.

@Repository // Spring creates the component and supplies its constructor dependencies.
class ClaimRepository {
    private final JdbcClient db; // final keeps the injected client reference stable.

    ClaimRepository(JdbcClient db) {
        this.db = db; // Save the constructor argument for later queries.
    }

    /** All existing records block reuse except an expired hold after successful cleanup. */
    boolean available(String key) {
        // NOT EXISTS yields exactly one boolean. The parameter never becomes part of the SQL text.
        return db.sql("""
                SELECT NOT EXISTS (SELECT 1 FROM platform.handles WHERE handle=:key
                    AND (status <> 'HELD' OR hold_until > statement_timestamp()))
                """).param("key", key).query(Boolean.class).single(); // Decode the one result.
    }

    /** Increment under the user's row lock. Concurrent attempts cannot spend the same slot. */
    boolean admit(UUID owner) {
        // The current UTC hour starts a fresh budget. Existing attempts survive a process restart.
        // A pending or suspended account cannot reserve a slot, even if its session was once valid.
        return db.sql("""
                UPDATE platform.users SET claim_hour=clock.hour,
                    claim_attempts=CASE WHEN claim_hour=clock.hour THEN claim_attempts+1 ELSE 1 END
                FROM (SELECT floor(extract(epoch FROM statement_timestamp())/3600)::bigint AS hour) clock
                WHERE id=:owner AND status='ACTIVE' AND email_verified_at IS NOT NULL
                    AND (claim_hour IS DISTINCT FROM clock.hour OR claim_attempts<5)
                """).param("owner", owner).update() == 1; // A row count of zero means no permission or budget.
    }

    /** Use both unique indexes to settle contests, including two names submitted by one user. */
    boolean insert(UUID owner, String key) {
        // Expired holds can be collected lazily. Pending cleanup and permanent retirement never qualify.
        db.sql("""
                DELETE FROM platform.handles WHERE handle=:key AND status='HELD'
                    AND hold_until<=statement_timestamp()
                """).param("key", key).update(); // Executes inside the same claim transaction.
        // ON CONFLICT lets the service report a normal collision without aborting the budget update.
        return db.sql("""
                INSERT INTO platform.handles(user_id,handle) VALUES (:owner,:key) ON CONFLICT DO NOTHING
                """).param("owner", owner).param("key", key).update() == 1; // Only one writer can insert.
    }

    /** Internal query projection. A dedicated public record adds the derived URL at the service boundary. */
    record Owned(String handle, String desiredMode, String appliedMode, String status) {}

    java.util.Optional<Owned> owned(UUID owner) {
        // The ownership predicate runs in PostgreSQL before any columns reach the application.
        return db.sql("""
                SELECT handle,desired_mode,applied_mode,status FROM platform.handles WHERE user_id=:owner
                """).param("owner", owner).query(Owned.class).optional(); // Zero or one thanks to V7.
    }

    /** A public lookup is a single boolean, including the owner's active status in the same query. */
    boolean hosted(String key) {
        // Never retrieve a draft, private contact detail or login method here.
        return db.sql("""
                SELECT EXISTS (SELECT 1 FROM platform.handles h JOIN platform.users u ON u.id=h.user_id
                    WHERE h.handle=:key AND h.status='ACTIVE' AND u.status='ACTIVE'
                    AND h.desired_mode='HOSTED' AND h.applied_mode='HOSTED')
                """).param("key", key).query(Boolean.class).single(); // Any mismatch is treated as absent.
    }
}
