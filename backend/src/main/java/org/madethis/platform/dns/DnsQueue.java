/*
 * PostgreSQL remembers the desired change when a JVM stops or a request times out.
 * A lease gives one worker a limited time to handle one revision.
 * SKIP LOCKED lets another process pick a different job without waiting.
 * Commit the lease before network work and open a new transaction to finish.
 * Expiry permits recovery. The lease ID prevents a late result winning that race.
 * The revision protects a newer owner choice even if the former worker still runs.
 * A successful readback replaces the last verified observations all at once.
 */
package org.madethis.platform.dns;

import java.util.*; // UUID leases, exact observed records and optional work.
import java.util.concurrent.ThreadLocalRandom; // Spread retries over different seconds.
import org.springframework.jdbc.core.simple.JdbcClient; // Bind typed values to SQL.
import org.springframework.stereotype.Service; // Spring supplies collaborators.
import org.springframework.transaction.annotation.Transactional; // Scope database locks to one method.
import tools.jackson.databind.ObjectMapper; // Read typed JSON after a restart.

@Service
class DnsQueue {
    private final JdbcClient db;
    private final DnsStore store;
    private final ObjectMapper json;
    private final org.madethis.platform.claim.ClaimRepository claims; // Share the exact same hold rules.

    DnsQueue(JdbcClient db, DnsStore store, ObjectMapper json, org.madethis.platform.claim.ClaimRepository claims) {
        this.claims = claims;
        this.db = db;
        this.store = store;
        this.json = json;
    }

    /** Save the provider ID and last confirmed value. Names derive from the claim. */
    record Seen(String id, String type, String value) {}
    record Work(UUID handleId, String handle, long revision, String action, String target, String observed,
                String state, int attempts, UUID lease) {}

    /** Consume an attempt when acquired, including a worker that crashes before returning. */
    @Transactional
    Optional<Work> take() {
        if (!store.enabled()) return Optional.empty(); // Disabled production installations never lease jobs.
        db.sql("""
                UPDATE platform.dns_jobs SET state='FAILED',error='LEASE_EXPIRED',lease=NULL,lease_until=NULL
                WHERE scope=:scope AND attempts=5 AND lease_until<=now()
                """).param("scope",store.scope()).update(); // A fifth crash must not schedule a sixth write.
        return db.sql("""
                WITH candidate AS (
                    SELECT j.handle_id,h.handle FROM platform.dns_jobs j
                    JOIN platform.handles h ON h.id=j.handle_id AND h.revision=j.revision
                    JOIN platform.users u ON u.id=h.user_id
                    WHERE j.scope=:scope AND j.state<>'FAILED' AND j.due<=now() AND j.attempts<5
                      AND (j.lease_until IS NULL OR j.lease_until<=now())
                      AND (j.action<>'EXTERNAL' OR (h.status='ACTIVE' AND u.status='ACTIVE'
                           AND EXISTS(SELECT 1 FROM platform.controls WHERE NOT hold_external)))
                    ORDER BY (j.action='EXTERNAL'),j.due LIMIT 1 FOR UPDATE OF j SKIP LOCKED
                )
                UPDATE platform.dns_jobs j SET lease=gen_random_uuid(),lease_until=now()+interval '2 minutes',
                    attempts=attempts+1 FROM candidate c WHERE c.handle_id=j.handle_id
                RETURNING j.handle_id,c.handle,j.revision,j.action,j.target::text,j.observed::text,j.state,j.attempts,j.lease
                """).param("scope",store.scope()).query(Work.class).optional();
    }

    /** Fence every mutation and completion by claim, revision, lease token and deadline. */
    boolean current(Work work) {
        return db.sql("""
                SELECT EXISTS(SELECT 1 FROM platform.dns_jobs j JOIN platform.handles h ON h.id=j.handle_id
                    JOIN platform.users u ON u.id=h.user_id
                    WHERE j.handle_id=:id AND j.lease=:lease AND j.lease_until>clock_timestamp()
                    AND h.revision=:rev AND j.revision=:rev AND j.scope=:scope
                    AND (j.action<>'EXTERNAL' OR (h.status='ACTIVE' AND u.status='ACTIVE')))
                """).param("id",work.handleId()).param("lease",work.lease()).param("rev",work.revision())
                .param("scope",store.scope()).query(Boolean.class).single();
    }

    /** Readback must account for every requested entry before we call this method. */
    @Transactional
    void verified(Work work, List<Seen> records) {
        // update: For release lock the user before the claim, matching confirmation and account writes.
        UUID owner = null;
        if (work.action().equals("RELEASE")) {
            owner = db.sql("""
                    SELECT u.id FROM platform.users u JOIN platform.handles h ON u.id=h.user_id
                    WHERE h.id=:id FOR UPDATE OF u
                    """).param("id",work.handleId()).query(UUID.class).optional().orElse(null);
        }
        // Keep the same lock order as the service. Recheck the lease after waiting for either row.
        db.sql("SELECT id FROM platform.handles WHERE id=:id FOR UPDATE").param("id",work.handleId())
                .query(UUID.class).optional();
        db.sql("SELECT handle_id FROM platform.dns_jobs WHERE handle_id=:id FOR UPDATE")
                .param("id",work.handleId()).query(UUID.class).optional();
        if (!current(work)) {
            abandon(work); // A newer version will inspect the provider again.
            return;
        }
        boolean external = work.action().equals("EXTERNAL");
        if (external == records.isEmpty()) throw new IllegalStateException("Incomplete DNS observation");
        db.sql("UPDATE platform.handles SET applied_mode=desired_mode WHERE id=:id")
                .param("id",work.handleId()).update(); // Keep the previous mode until matching provider data.
        if (!external) {
            db.sql("DELETE FROM platform.dns_jobs WHERE handle_id=:id")
                    .param("id",work.handleId()).update(); // Return capacity only after verified absence.
            // update: MailLifecycle owns the last step when a mailbox remains attached.
            if (work.action().equals("RELEASE") && !store.hasMailbox(work.handleId()) && (owner==null || !claims.finishRelease(owner,work.handle(),true)))
                throw new IllegalStateException("Release state changed"); // Roll back deletion and keep quarantine.
            return;
        }
        // A short follow-up checks provider stability. Public resolvers can still cache older answers.
        String state = work.state().equals("PENDING") ? "ACCEPTED" : "ACTIVE";
        db.sql("""
                UPDATE platform.dns_jobs SET state=:state,observed=cast(:seen AS jsonb),reserved=:size,
                    lease=NULL,lease_until=NULL,attempts=0,error=NULL,due=now()+:seconds*interval '1 second'
                WHERE handle_id=:id
                """).param("state",state).param("seen",json.writeValueAsString(records))
                .param("size",records.size()).param("seconds",state.equals("ACCEPTED") ? 10 : 900)
                .param("id",work.handleId()).update();
    }

    /** Keep previously verified records and capacity on ambiguous or partial outcomes. */
    @Transactional
    void failed(Work work, String code, boolean retryable, long retryAfter) {
        boolean retry = retryable && work.attempts()<5;
        long seconds = Math.max(retryAfter, (1L << work.attempts()) + ThreadLocalRandom.current().nextInt(3));
        int changed = db.sql("""
                UPDATE platform.dns_jobs SET state=:state,error=:error,lease=NULL,lease_until=NULL,
                    due=now()+:seconds*interval '1 second'
                WHERE handle_id=:id AND revision=:rev AND lease=:lease AND lease_until>clock_timestamp()
                """).param("state",retry ? "PENDING" : "FAILED").param("error",code).param("seconds",seconds)
                .param("id",work.handleId()).param("rev",work.revision()).param("lease",work.lease()).update();
        if (changed == 0) abandon(work); // A superseding request retains its own error and retry budget.
    }

    private void abandon(Work work) {
        db.sql("""
                UPDATE platform.dns_jobs SET lease=NULL,lease_until=NULL
                WHERE handle_id=:id AND lease=:lease AND revision<>:rev
                """).param("id",work.handleId()).param("lease",work.lease()).param("rev",work.revision()).update();
    }
}
