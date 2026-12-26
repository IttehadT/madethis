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

import java.time.OffsetDateTime; // PostgreSQL timestamps with time zone map to absolute instants.
import java.util.UUID; // Internal owner identifier from the authenticated request.
import org.springframework.jdbc.core.simple.JdbcClient; // Bind named parameters as data.
import org.springframework.stereotype.Repository; // Register the persistence component.

@Repository // Spring creates the component and supplies its constructor dependencies.
public class ClaimRepository {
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
                    AND (claim_after IS NULL OR claim_after<=statement_timestamp())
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

    /** update: One statement keeps the claim and account deadline in the same snapshot. */
    record Current(String handle, String desiredMode, String appliedMode, String status, OffsetDateTime claimAfter, boolean published) {}

    Current current(UUID owner) {
        // A LEFT JOIN still returns the active account when there is no longer a handle row attached.
        // CASE hides expired deadlines. The client does not decide when the restriction ends.
        return db.sql("""
                SELECT h.handle,h.desired_mode,h.applied_mode,coalesce(h.status,'UNCLAIMED') AS status,
                    CASE WHEN u.claim_after>statement_timestamp() THEN u.claim_after END AS claim_after,
                    EXISTS(SELECT 1 FROM platform.publications p WHERE p.handle_id=h.id) AS published
                FROM platform.users u LEFT JOIN platform.handles h ON h.user_id=u.id
                WHERE u.id=:owner AND u.status='ACTIVE'
                """).param("owner", owner).query(Current.class).optional()
                .orElseThrow(() -> new ClaimService.Rejected("ACCESS_DENIED")); // Suspension can race a dashboard read.
    }

    /** A public lookup is a single boolean, including the owner's active status in the same query. */
    boolean hosted(String key) {
        // Never retrieve a draft, private contact detail or login method here.
        return db.sql("""
                SELECT EXISTS (SELECT 1 FROM platform.handles h JOIN platform.users u ON u.id=h.user_id
                    WHERE h.handle=:key AND h.status='ACTIVE' AND u.status='ACTIVE'
                    AND h.desired_mode='HOSTED' AND h.applied_mode='HOSTED'
                    AND NOT EXISTS (SELECT 1 FROM platform.dns_jobs j WHERE j.handle_id=h.id))
                """).param("key", key).query(Boolean.class).single(); // Any mismatch is treated as absent.
    }

    /**
     * update: Start the account cooldown after cleanup. A former mail name never expires.
     * An outstanding job always blocks detachment, including a partially applied external change.
     */
    public boolean finishRelease(UUID owner, String key, boolean cleanup) {
        // RETURNING passes the same deadline to the account update without a second clock reading.
        // The identity lock is already held. The owner and expected name must still match at write time.
        return db.sql("""
                WITH released AS (
                    UPDATE platform.handles SET user_id=NULL, revision=revision+1,
                        status=CASE WHEN mail_used OR blocked THEN 'RETIRED' ELSE 'HELD' END,
                        hold_until=CASE WHEN NOT mail_used AND NOT blocked THEN statement_timestamp()+interval '720 hours' END
                    WHERE user_id=:owner AND handle=:key AND status=:expected
                        AND NOT EXISTS (SELECT 1 FROM platform.dns_jobs j WHERE j.handle_id=handles.id)
                        AND NOT EXISTS (SELECT 1 FROM platform.email_aliases a WHERE a.handle_id=handles.id)
                        AND desired_mode='HOSTED' AND applied_mode='HOSTED'
                    RETURNING statement_timestamp()+interval '720 hours' AS claim_after
                )
                UPDATE platform.users SET claim_after=released.claim_after FROM released WHERE id=:owner
                """).param("owner", owner).param("key", key)
                .param("expected",cleanup ? "CLEANUP" : "ACTIVE").update() == 1; // Require the correct transition.
    }
}
