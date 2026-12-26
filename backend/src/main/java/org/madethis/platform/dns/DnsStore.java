/*
 * One handle has one desired action, one reservation and at most one lease.
 * A row in dns_inventory is the shared lock for allocating scarce records.
 * PostgreSQL reads the sum only after taking that lock so concurrent writers
 * see the previous committed allocation under READ COMMITTED isolation.
 * Deleting records needs no new capacity and remains possible during an outage.
 * Both the claim and job change in the transaction opened by DnsService.
 * No provider call runs while these row locks are held.
 */
package org.madethis.platform.dns;

import java.nio.charset.StandardCharsets; // Derive a stable local scope without storing a domain.
import java.util.UUID; // Application identifiers and inventory scope.
import org.madethis.platform.config.PublicIdentity; // Validated canonical installation.
import org.springframework.core.env.Environment; // Server settings only.
import org.springframework.jdbc.core.simple.JdbcClient; // Named SQL parameters.
import org.springframework.stereotype.Repository; // Register the persistence component.
import tools.jackson.databind.ObjectMapper; // Encode typed records in PostgreSQL JSON.

@Repository
class DnsStore {
    private final JdbcClient db; // Shared transaction-aware client.
    private final ObjectMapper json; // Spring's configured JSON codec.
    private final UUID scope; // A different installation must never inherit another zone's job.
    private final boolean local; // Local mode can only use the simulation.
    private final boolean enabled; // Fail closed when production DNS is disabled.

    DnsStore(JdbcClient db, ObjectMapper json, PublicIdentity site, Environment env) {
        this.db = db;
        this.json = json;
        local = "local".equals(env.getRequiredProperty("APP_ENV"));
        enabled = local || env.getProperty("DNS_ENABLED", Boolean.class, false);
        String zone = local ? "simulation" : "cloud:" + env.getProperty("CF_ZONE_ID", "");
        scope = UUID.nameUUIDFromBytes((zone + "/" + site.baseDomain()).getBytes(StandardCharsets.UTF_8));
    }

    // Spring may wrap a repository in a proxy. Access its initialized target through methods.
    boolean enabled() { return enabled; }
    boolean local() { return local; }
    UUID scope() { return scope; }

    boolean acceptingExternal() {
        return db.sql("SELECT NOT hold_external FROM platform.controls").query(Boolean.class).single();
    }

    record Claim(UUID id, String handle, long revision, String status, String desiredMode, String appliedMode) {}

    Claim owned(UUID owner, boolean lock) {
        // Only our constant suffix is concatenated. Every external value is a parameter.
        return db.sql("""
                SELECT id,handle,revision,status,desired_mode,applied_mode FROM platform.handles
                WHERE user_id=:owner
                """ + (lock ? " FOR UPDATE" : "")).param("owner",owner).query(Claim.class).optional()
                .orElseThrow(() -> new DnsService.Refusal("NO_HANDLE"));
    }

    record View(String handle, long revision, String action, String state, String target, String observed,
                int attempts, String error) {}

    View view(UUID owner) {
        // Read the job and claim together. Never accept an owner or record ID from a query parameter.
        return db.sql("""
                SELECT h.handle,h.revision,coalesce(j.action,'HOSTED') AS action,CASE WHEN h.status='CLEANUP'
                    AND EXISTS(SELECT 1 FROM platform.email_aliases a WHERE a.handle_id=h.id AND a.state='FAILED')
                    THEN 'FAILED' ELSE coalesce(j.state,'HOSTED') END AS state,
                    j.target::text,coalesce(j.observed,'[]'::jsonb)::text AS observed,coalesce(j.attempts,0) AS attempts,
                    j.error FROM platform.handles h LEFT JOIN platform.dns_jobs j ON j.handle_id=h.id
                WHERE h.user_id=:owner AND (j.scope IS NULL OR j.scope=:scope)
                """).param("owner",owner).param("scope",scope).query(View.class).optional()
                .orElseThrow(() -> new DnsService.Refusal("NO_HANDLE"));
    }

    DnsPolicy.Target decode(String raw) {
        return raw==null ? null : json.readValue(raw,DnsPolicy.Target.class); // A withdrawal has no new target.
    }

    java.util.List<DnsPolicy.Entry> observed(View view, String name) {
        return java.util.Arrays.stream(json.readValue(view.observed(),DnsQueue.Seen[].class))
                .map(row -> new DnsPolicy.Entry(row.type(),DnsPolicy.name(name,row.type()),row.value()))
                .toList(); // Omit provider IDs and reconstruct the hostname from current settings.
    }

    record Allocation(UUID id, String handle, int reserved) {}

    java.util.List<Allocation> allocations() {
        // Every outstanding external claim consumes at least one of the 150 slots.
        return db.sql("""
                SELECT h.id,h.handle,j.reserved FROM platform.dns_jobs j JOIN platform.handles h ON h.id=j.handle_id
                WHERE j.scope=:scope AND j.reserved>0 LIMIT 151
                """).param("scope",scope).query(Allocation.class).list();
    }

    void inventory(int capacity) {
        // A refresh replaces the entire observation including its freshness deadline.
        db.sql("""
                INSERT INTO platform.dns_inventory(scope,capacity) VALUES (:scope,:capacity)
                ON CONFLICT (singleton) DO UPDATE SET scope=excluded.scope,capacity=excluded.capacity,checked_at=now()
                """).param("scope",scope).param("capacity",capacity).update();
    }

    boolean hasMailbox(UUID id) {
        return db.sql("SELECT EXISTS(SELECT 1 FROM platform.email_aliases WHERE handle_id=:id)")
                .param("id",id).query(Boolean.class).single();
    }

    boolean hasJob(UUID id) {
        return db.sql("SELECT EXISTS(SELECT 1 FROM platform.dns_jobs WHERE handle_id=:id)")
                .param("id",id).query(Boolean.class).single(); // Caller already locked this claim.
    }

    void withdraw(Claim claim, String action) {
        // update: Hold ownership while external records might still exist. Suspension never frees the label.
        boolean suspend = action.equals("SUSPEND");
        boolean pending = hasJob(claim.id());
        if (pending) enqueue(claim,action,null,0); // Retain reservations and supersede earlier intent.
        // update: A hosted mailbox may still need provider cleanup after its last DNS job.
        else if ((!suspend && !hasMailbox(claim.id())) || !claim.appliedMode().equals("HOSTED") || !claim.desiredMode().equals("HOSTED"))
            throw new DnsService.Refusal("RELEASE_UNAVAILABLE");
        db.sql("UPDATE platform.handles SET status=:status,revision=revision+:increment WHERE id=:id")
                .param("status",suspend ? "SUSPENDED" : "CLEANUP").param("increment",pending ? 0 : 1)
                .param("id",claim.id()).update(); // enqueue already advanced a pending revision.
    }

    void blockForDeletion(UUID id) {
        // This transition stays inside the erasure transaction. Other readers never see it as active.
        db.sql("UPDATE platform.handles SET blocked=true,status='ACTIVE' WHERE id=:id AND status='SUSPENDED'")
                .param("id", id).update(); // finishRelease will make this name permanently unavailable.
    }

    Claim moderation(UUID actor, UUID id, String reason) {
        // Membership is read inside the same transaction as the immutable audit decision.
        if (!db.sql("SELECT EXISTS(SELECT 1 FROM platform.user_roles WHERE user_id=:actor AND role='ADMIN')")
                .param("actor",actor).query(Boolean.class).single()) throw new DnsService.Refusal("ACCESS_DENIED");
        var claim = db.sql("""
                SELECT id,handle,revision,status,desired_mode,applied_mode FROM platform.handles
                WHERE id=:id AND status IN ('ACTIVE','SUSPENDED') FOR UPDATE
                """).param("id",id).query(Claim.class).optional()
                .orElseThrow(() -> new DnsService.Refusal("NO_HANDLE"));
        if (claim.status().equals("SUSPENDED") && !failedCleanup(id,"SUSPEND"))
            throw new DnsService.Refusal("HANDLE_LOCKED"); // Only a failed removal needs another decision.
        db.sql("INSERT INTO platform.handle_suspensions(actor,handle_id,reason) VALUES (:actor,:id,:reason)")
                .param("actor",actor).param("id",id).param("reason",reason).update();
        return claim;
    }

    boolean failedCleanup(UUID id, String action) {
        return db.sql("""
                SELECT EXISTS(SELECT 1 FROM platform.dns_jobs WHERE handle_id=:id AND action=:action AND state='FAILED')
                    OR EXISTS(SELECT 1 FROM platform.email_aliases WHERE handle_id=:id AND state='FAILED')
                """).param("id",id).param("action",action).query(Boolean.class).single();
    }

    void expireAudit() {
        db.sql("DELETE FROM platform.handle_suspensions WHERE decided_at<now()-interval '90 days'").update();
    }

    void enqueue(Claim claim, String action, DnsPolicy.Target target, int count) {
        // Lock the existing job after the claim. Preserve its reservation across replacements.
        var old = db.sql("""
                SELECT reserved FROM platform.dns_jobs WHERE handle_id=:id AND scope=:scope FOR UPDATE
                """).param("id",claim.id()).param("scope",scope).query(Integer.class).optional().orElse(0);
        int slots = Math.max(old, count); // Reconciliation removes incompatible old entries before adding new ones.
        if (count > 0) {
            int cap = db.sql("""
                    SELECT capacity FROM platform.dns_inventory WHERE singleton AND scope=:scope
                        AND checked_at>now()-interval '5 minutes' FOR UPDATE
                    """).param("scope",scope).query(Integer.class).optional()
                    .orElseThrow(() -> new DnsService.Refusal("DNS_INVENTORY"));
            int taken = db.sql("SELECT coalesce(sum(reserved),0) FROM platform.dns_jobs")
                    .query(Integer.class).single(); // Separate statement sees any writer we waited behind.
            if (taken - old + slots > cap) throw new DnsService.Refusal("DNS_CAPACITY");
        }
        // Do not discard an active lease. Its owner must finish or expire before another provider call.
        int written = db.sql("""
                INSERT INTO platform.dns_jobs(handle_id,scope,revision,action,target,reserved)
                VALUES (:id,:scope,:revision,:action,cast(:target AS jsonb),:slots)
                ON CONFLICT (handle_id) DO UPDATE SET revision=excluded.revision,action=excluded.action,
                    target=excluded.target,reserved=excluded.reserved,state='PENDING',attempts=0,due=now(),error=NULL
                WHERE dns_jobs.scope=excluded.scope AND dns_jobs.revision<excluded.revision
                """).param("id",claim.id()).param("scope",scope).param("revision",claim.revision()+1)
                .param("action",action).param("target",target == null ? null : json.writeValueAsString(target))
                .param("slots",slots).update();
        if (written != 1) throw new DnsService.Refusal("DNS_INVENTORY"); // A different zone needs operator review.
        int changed = db.sql("""
                UPDATE platform.handles SET desired_mode=:mode,revision=revision+1
                WHERE id=:id AND revision=:expected
                """).param("mode",action.equals("EXTERNAL") ? "EXTERNAL" : "HOSTED")
                .param("id",claim.id()).param("expected",claim.revision()).update();
        if (changed != 1) throw new DnsService.Refusal("VERSION_CONFLICT"); // Roll back the entire reservation.
    }
}
