/*
 * Observe rule and destination inventory before activating or deleting anything.
 * A lease commits before the provider call. An expired lease is recoverable.
 * An invitation can deliver a real email, so record the attempt before calling.
 * If its ID is lost, stop for review instead of adopting an unrelated address.
 * A provider rule is identified by its literal recipient, marker and known ID.
 * Confirm absence before releasing a slot. Failed removals remain reserved.
 * The same code runs under the local timer and deterministic integration tests.
 */
package org.madethis.platform.mail;

import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import static org.madethis.platform.mail.Mailbox.Problem;

@Service
class RouteWorker {
    private final JdbcTemplate db;
    private final MailRouting routing;
    private final RoutingProvider provider;
    private final TransactionTemplate tx;
    private final int cap;

    RouteWorker(JdbcTemplate db,MailRouting routing,RoutingProvider provider,TransactionTemplate tx,Environment env) {
        this.db=db;
        this.routing=routing;
        this.provider=provider;
        this.tx=tx;
        cap=Math.clamp(env.getProperty("MAIL_ROUTE_CAP",Integer.class,150),0,150);
    }

    @Scheduled(fixedDelay=60000)
    void refresh() {
        if (!routing.enabled()) return;
        // update: Reclaim abandoned verification slots through the same verified removal path.
        db.update("""
                UPDATE platform.email_aliases SET state='DISABLING',operation='REMOVE',revision=revision+1,
                    attempts=0,due=now() WHERE scope=? AND state IN ('VERIFYING','READY')
                    AND started_at<now()-interval '24 hours'
                """,routing.scope());
        int limit=0;
        try {
            var inventory=provider.list();
            var ids=new HashSet<>(db.queryForList("""
                    SELECT destination_id FROM platform.email_aliases WHERE scope=? AND destination_id IS NOT NULL LIMIT 151
                    """,String.class,routing.scope()));
            var rules=new HashSet<>(db.queryForList("""
                    SELECT rule_id FROM platform.email_aliases WHERE scope=? AND rule_id IS NOT NULL LIMIT 151
                    """,String.class,routing.scope()));
            long otherDest=inventory.destinations().stream().filter(e -> !ids.contains(e.id())).count();
            long otherRules=inventory.rules().stream().filter(e -> !rules.contains(e.id())).count();
            limit=Math.max(0,Math.min(cap,175-(int)Math.max(otherDest,otherRules))); // Keep 25 places unused.
        } catch (RuntimeException failure) { /* Closed admission until a complete inventory succeeds. */ }
        db.update("""
                INSERT INTO platform.routing_capacity(scope,capacity) VALUES (?,?)
                ON CONFLICT(singleton) DO UPDATE SET scope=excluded.scope,capacity=excluded.capacity,inspected_at=now()
                """,routing.scope(),limit);
    }

    private record Job(UUID id,long revision,UUID lease,String name,String destination,String destId,String ruleId,
                       String action,boolean attempted,int attempts) {
        @Override public String toString() { return "[private routing job]"; }
    }

    @Scheduled(fixedDelay=2500)
    void runOne() {
        if (!routing.enabled()) return;
        // A bounded retry count also covers a JVM crash on the fifth attempt.
        db.update("""
                UPDATE platform.email_aliases SET state='FAILED',operation=NULL,lease=NULL,lease_until=NULL
                WHERE scope=? AND attempts=5 AND lease_until<=now()
                """,routing.scope());
        var jobs=db.query("""
                WITH next AS (SELECT a.handle_id,h.handle FROM platform.email_aliases a
                    JOIN platform.handles h ON h.id=a.handle_id JOIN platform.users u ON u.id=h.user_id
                    WHERE a.scope=? AND a.operation IS NOT NULL AND a.due<=now() AND a.attempts<5
                      AND (a.lease_until IS NULL OR a.lease_until<=now())
                      AND (a.operation='REMOVE' OR (h.status='ACTIVE' AND u.status='ACTIVE'
                            AND EXISTS(SELECT 1 FROM platform.controls WHERE NOT hold_alias)))
                    ORDER BY (a.operation<>'REMOVE'),a.due LIMIT 1 FOR UPDATE OF a SKIP LOCKED)
                UPDATE platform.email_aliases a SET lease=gen_random_uuid(),lease_until=now()+interval '90 seconds',
                attempts=attempts+1 FROM next n WHERE a.handle_id=n.handle_id
                RETURNING a.handle_id,a.revision,a.lease,n.handle,a.destination,a.destination_id,a.rule_id,
                    a.operation,a.attempted,a.attempts
                """,(r,i)->new Job(r.getObject(1,UUID.class),r.getLong(2),r.getObject(3,UUID.class),
                routing.address(r.getString(4)),r.getString(5),r.getString(6),r.getString(7),r.getString(8),
                r.getBoolean(9),r.getInt(10)),routing.scope());
        if (jobs.isEmpty()) return;
        var job=jobs.getFirst();
        try { apply(job); }
        catch (RuntimeException failure) {
            boolean stop=job.attempts()>=5 || failure instanceof Problem p && p.code.equals("ROUTE_CONFLICT");
            db.update("""
                    UPDATE platform.email_aliases SET state=CASE WHEN ? THEN 'FAILED' ELSE state END,
                        operation=CASE WHEN ? THEN NULL ELSE operation END,due=now()+?*interval '1 second'
                    WHERE handle_id=? AND revision=? AND lease=?
                    """,stop,stop,1<<job.attempts(),job.id(),job.revision(),job.lease());
        } finally {
            db.update("UPDATE platform.email_aliases SET lease=NULL,lease_until=NULL WHERE handle_id=? AND lease=?",
                    job.id(),job.lease()); // A newer owner decision may have superseded this job.
        }
    }

    private void apply(Job j) {
        var inventory=provider.list();
        var dest=inventory.find(inventory.destinations(),j.destination());
        var rule=inventory.find(inventory.rules(),j.name());
        String marker="mail-"+j.id();
        if (rule!=null && (!marker.equals(rule.marker()) || j.ruleId()!=null && !rule.id().equals(j.ruleId())))
            throw new Problem("ROUTE_CONFLICT");
        if (dest!=null && !dest.id().equals(j.destId())) throw new Problem("ROUTE_CONFLICT");
        if (j.action().equals("REMOVE")) {
            if (rule!=null) provider.remove(rule.id(),true);
            var remaining=provider.list();
            if (remaining.find(remaining.rules(),j.name())!=null) throw new Problem("ROUTE_CONFLICT");
            if (dest!=null) provider.remove(dest.id(),false); // Only a destination created exclusively by this installation.
            var last=provider.list();
            if (last.find(last.destinations(),j.destination())!=null) throw new Problem("ROUTE_CONFLICT");
            db.update("""
                    UPDATE platform.email_aliases SET state='DISABLED',destination=NULL,destination_id=NULL,
                        verified_at=NULL,rule_id=NULL,operation=NULL,attempts=0
                    WHERE handle_id=? AND revision=? AND lease=?
                    """,j.id(),j.revision(),j.lease());
            return;
        }
        if (j.action().equals("VERIFY")) {
            if (rule!=null) throw new Problem("ROUTE_CONFLICT");
            if (dest==null) {
                if (j.attempted() || db.update("""
                        UPDATE platform.email_aliases SET attempted=true WHERE handle_id=? AND revision=? AND lease=?
                        """,j.id(),j.revision(),j.lease())!=1) throw new Problem("ROUTE_CONFLICT");
                String id=provider.request(j.destination()); // Do not repeat an ambiguous invitation.
                db.update("UPDATE platform.email_aliases SET destination_id=? WHERE handle_id=? AND lease=?",
                        id,j.id(),j.lease()); // A concurrent removal still needs this ID.
            }
            boolean verified=dest!=null && dest.verified();
            db.update("""
                    UPDATE platform.email_aliases SET state=CASE WHEN ? THEN 'READY' ELSE 'VERIFYING' END,
                        verified_at=CASE WHEN ? THEN now() END,operation=CASE WHEN ? THEN NULL ELSE 'VERIFY' END,
                        attempts=0,due=now()+interval '2 minutes'
                    WHERE handle_id=? AND revision=? AND lease=?
                    """,verified,verified,verified,j.id(),j.revision(),j.lease());
            return;
        }
        if (dest==null || !dest.verified()) throw new Problem("ROUTE_CONFLICT");
        if (rule==null) {
            if (inventory.rules().size()>=175) throw new Problem("ROUTE_CONFLICT");
            // update: If creation succeeds but its reply is lost, this name may have received mail.
            // Reserve it permanently before the external call. A later cleanup cannot erase that fact.
            if (db.update("""
                    UPDATE platform.handles SET mail_used=true WHERE id=? AND status='ACTIVE'
                      AND EXISTS(SELECT 1 FROM platform.email_aliases WHERE handle_id=? AND revision=? AND lease=?)
                    """,j.id(),j.id(),j.revision(),j.lease())!=1) throw new Problem("ROUTE_CONFLICT");
            provider.create(j.name(),marker);
        }
        var check=provider.list();
        var actual=check.find(check.rules(),j.name());
        if (actual==null || !actual.verified() || !marker.equals(actual.marker())) throw new Problem("ROUTE_CONFLICT");
        tx.executeWithoutResult(t -> {
            // Preserve retirement history even when a release raced the provider call.
            db.update("UPDATE platform.handles SET mail_used=true WHERE id=?",j.id());
            db.update("""
                    UPDATE platform.email_aliases SET state='ACTIVE',operation=NULL,attempts=0,rule_id=?
                    WHERE handle_id=? AND revision=? AND lease=? AND lease_until>now()
                    """,actual.id(),j.id(),j.revision(),j.lease());
        });
    }
}
