/*
 * Only the claim label, status and report categories belong in the review queue.
 * Use the immutable handle UUID for every decision, including a restoration.
 * A second report of the same kind leaves the original timestamp unchanged.
 * Page by a stable UUID cursor to avoid an unbounded scan into application memory.
 * Suspended handles remain reviewable when their reports expire.
 * A restored handle always starts hosted with no attached provider route.
 * All writes below use the transaction and actor checked by Moderation.
 */
package org.madethis.platform.operations;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ReviewStore {
    private final JdbcClient db; // Named parameters are bound separately from SQL.

    ReviewStore(JdbcClient db) { this.db = db; }

    void report(String label, String reason) {
        // A missing or released claim inserts zero rows. The public response stays identical.
        db.sql("""
                INSERT INTO platform.reports(handle_id,reason)
                SELECT id,:reason FROM platform.handles WHERE handle=:label AND status IN ('ACTIVE','SUSPENDED')
                ON CONFLICT DO NOTHING
                """).param("label", label).param("reason", reason).update();
    }

    boolean admin(UUID actor) {
        return db.sql("SELECT EXISTS(SELECT 1 FROM platform.user_roles WHERE user_id=:id AND role='ADMIN')")
                .param("id", actor).query(Boolean.class).single(); // Never trust a role in a form.
    }

    /** Each result describes the website only. No user ID or mail data crosses this boundary. */
    record Item(UUID id, String handle, String status, String reasons, long revision) {}

    List<Item> page(UUID after) {
        return db.sql("""
                SELECT h.id,h.handle,h.status,h.revision,
                       coalesce(string_agg(r.reason,',' ORDER BY r.reason),'') AS reasons
                FROM platform.handles h LEFT JOIN platform.reports r ON h.id=r.handle_id
                WHERE (cast(:after AS uuid) IS NULL OR h.id>:after)
                  AND (h.status='SUSPENDED' OR (h.status='ACTIVE' AND r.handle_id IS NOT NULL))
                GROUP BY h.id ORDER BY h.id LIMIT 20
                """).param("after", after).query(Item.class).list(); // One page per request.
    }

    boolean resolve(UUID actor, UUID id, long revision, boolean restore) {
        // Lock before testing cleanup. The DNS worker also locks the claim before completing its job.
        var locked = db.sql("""
                SELECT id FROM platform.handles WHERE id=:id AND status=:status AND revision=:rev FOR UPDATE
                """).param("id", id).param("status", restore ? "SUSPENDED" : "ACTIVE").param("rev", revision)
                .query(UUID.class).optional();
        if (locked.isEmpty()) return false; // A stale admin tab must reload.
        if (restore && db.sql("""
                UPDATE platform.handles h SET status='ACTIVE',revision=revision+1
                WHERE h.id=:id AND desired_mode='HOSTED' AND applied_mode='HOSTED'
                  AND EXISTS(SELECT 1 FROM platform.users u WHERE u.id=h.user_id AND u.status='ACTIVE')
                  AND NOT EXISTS(SELECT 1 FROM platform.dns_jobs WHERE handle_id=h.id)
                  AND NOT EXISTS(SELECT 1 FROM platform.email_aliases WHERE handle_id=h.id
                     AND (state<>'DISABLED' OR operation IS NOT NULL OR lease IS NOT NULL OR rule_id IS NOT NULL))
                """).param("id", id).update()!=1) return false; // No bypass while cleanup is pending or failed.
        int cleared = db.sql("DELETE FROM platform.reports WHERE handle_id=:id").param("id", id).update();
        if (!restore && cleared==0) return false; // A repeated dismissal has no effect.
        db.sql("INSERT INTO platform.handle_suspensions(actor,handle_id,reason) VALUES (:actor,:id,:decision)")
                .param("actor", actor).param("id", id).param("decision", restore ? "RESTORE" : "DISMISS").update();
        return true; // The audit and change commit together.
    }

    void expire() {
        db.sql("DELETE FROM platform.reports WHERE reported_at<now()-interval '90 days'").update();
    }
}
