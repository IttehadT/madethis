/*
 * Releasing a website also withdraws its personal email identity.
 * Suspension keeps ownership but immediately denies reads and writes.
 * DNS and mail providers finish independently, in either order.
 * Keep the user and claim linked until both have confirmed cleanup.
 * Deleting the alias then removes its messages and temporary events.
 * A sticky flag on the claim records whether this name must retire.
 * The same final registry write also sets the account's next claim date.
 */
package org.madethis.platform.mail;

import java.util.UUID;
import org.madethis.platform.claim.ClaimRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class MailLifecycle {
    private final JdbcTemplate db;
    private final ClaimRepository claims;

    MailLifecycle(JdbcTemplate db,ClaimRepository claims) {
        this.db=db;
        this.claims=claims;
    }

    /** Join the caller's handle transaction. A queued letter has not reached the relay. */
    @Transactional(propagation=Propagation.MANDATORY)
    void cancel(UUID claim) {
        db.update("""
                WITH stopped AS (
                    UPDATE platform.outbound_mail SET state='CANCELLED'
                    WHERE alias_id=? AND state='QUEUED' RETURNING message_id
                ) UPDATE platform.mail_messages SET delivery='CANCELLED' WHERE id IN (SELECT message_id FROM stopped)
                """,claim); // A submitted letter can no longer be recalled.
    }

    /** A new revision immediately invalidates provider reads begun before the withdrawal. */
    @Transactional(propagation=Propagation.MANDATORY)
    public boolean withdraw(UUID claim) {
        int count=db.update("""
                UPDATE platform.email_aliases SET state='DISABLING',operation='REMOVE',revision=revision+1,
                    due=now(),attempts=0 WHERE handle_id=? AND state<>'DISABLED'
                """,claim); // Preserve any live lease so an in-flight creation can report its ID.
        cancel(claim);
        return count>0;
    }

    /** Complete at most one release per tick. A suspension is deliberately absent here. */
    @Scheduled(fixedDelay=2000)
    @Transactional
    void finishOne() {
        record Cleared(UUID owner,UUID claim,String handle) {}
        var rows=db.query("""
                SELECT u.id,h.id,h.handle FROM platform.users u JOIN platform.handles h ON h.user_id=u.id
                JOIN platform.email_aliases a ON a.handle_id=h.id
                WHERE h.status='CLEANUP' AND a.state='DISABLED' AND a.operation IS NULL AND a.lease IS NULL
                    AND NOT EXISTS(SELECT 1 FROM platform.dns_jobs j WHERE j.handle_id=h.id)
                LIMIT 1 FOR UPDATE OF u,h,a SKIP LOCKED
                """,(r,i)->new Cleared(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3)));
        if (rows.isEmpty()) return; // One or both external withdrawals may still be running.
        var row=rows.getFirst();
        db.update("DELETE FROM platform.email_aliases WHERE handle_id=?",row.claim());
        if (!claims.finishRelease(row.owner(),row.handle(),true))
            throw new IllegalStateException("Release state changed"); // Roll back deletion too.
    }
}
