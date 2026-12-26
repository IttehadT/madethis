/*
 * A scheduled task takes one waiting job and commits a submission marker.
 * A short second transaction records what the relay actually reported.
 * Never hold a database connection across an SMTP call.
 * A restart with a missing result leaves an uncertain message for review.
 * Retries consume a separate physical attempt budget and have a hard ceiling.
 * Verified provider feedback uses receipt IDs through the operator-only table.
 * A bounce or complaint blocks later jobs for that recipient.
 */
package org.madethis.platform.mail;

import java.util.*;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.madethis.platform.mail.UserMailSender.*;

@Service
class Delivery {
    private final JdbcTemplate db;
    private final TransactionTemplate tx; // Explicit transactions let us release all locks before SMTP.
    private final UserMailSender sender;
    private final Outbox outbox;
    private final MailRouting routing;

    Delivery(JdbcTemplate db,TransactionTemplate tx,UserMailSender sender,Outbox outbox,MailRouting routing) {
        this.db=db;
        this.tx=tx;
        this.sender=sender;
        this.outbox=outbox;
        this.routing=routing;
    }

    @Scheduled(fixedDelay=3000)
    void runOne() { process(sender::submit); } // A method reference passes the real adapter to the shared workflow.

    void process(Function<Letter,Outcome> relay) {
        var letter=tx.execute(status->reserve());
        if (letter==null) return; // No job, no remaining allowance or a revoked alias.
        Outcome result;
        try { result=relay.apply(letter); }
        catch (RuntimeException lost) { result=Outcome.UNCERTAIN; } // Provider details may contain personal data.
        var outcome=result;
        tx.executeWithoutResult(status->{
            outbox.lockBudget();
            var attempts=db.queryForList("""
                    SELECT attempts FROM platform.outbound_mail WHERE id=? AND state='SUBMITTING' FOR UPDATE
                    """,Integer.class,letter.id());
            if (attempts.isEmpty()) return; // Recovery or verified feedback has already settled this job.
            int count=attempts.getFirst();
            String state=outcome==Outcome.TEMPORARY ? (count<3 ? "QUEUED" : "CANCELLED") : outcome.name();
            record(letter.id(),state,count==1 ? 60 : 300);
        });
    }

    private record Pending(Letter letter,UUID owner,String recipient,boolean valid) {}

    /** Atomically fence an attempt against other workers, disabling, deletion and release. */
    private Letter reserve() {
        outbox.lockBudget();
        reconcile();
        if (!routing.enabled() || !routing.sending()) return null;
        var rows=db.query("""
                SELECT o.id,h.handle,m.peer,m.subject,m.body,m.reference_id,o.owner_id,o.recipient_hash,
                    (h.status='ACTIVE' AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
                      AND a.scope=? AND a.state='ACTIVE' AND a.verified_at IS NOT NULL AND a.revision=o.revision
                      AND o.created_at>now()-interval '24 hours' AND o.attempts<3) AS valid
                FROM platform.outbound_mail o JOIN platform.mail_messages m ON m.id=o.message_id AND m.alias_id=o.alias_id
                JOIN platform.email_aliases a ON a.handle_id=o.alias_id AND a.owner_id=o.owner_id
                JOIN platform.handles h ON h.id=a.handle_id JOIN platform.users u ON u.id=h.user_id
                WHERE o.state='QUEUED' AND o.due<=now() ORDER BY o.created_at LIMIT 1
                FOR UPDATE OF h,a,o,m SKIP LOCKED
                """,(r,i)->new Pending(new Letter(r.getObject(1,UUID.class),routing.address(r.getString(2)),
                    r.getString(3),r.getString(4),r.getString(5),r.getString(6)),
                    r.getObject(7,UUID.class),r.getString(8),r.getBoolean(9)),routing.scope());
        if (rows.isEmpty()) return null;
        var job=rows.getFirst();
        UUID id=job.letter().id();
        if (!job.valid() || outbox.blocked(job.owner(),job.recipient())) {
            record(id,"CANCELLED",0);
            return null;
        }
        // Retries must also fit the provider budget, even after today's reservations fit.
        boolean full=Boolean.TRUE.equals(db.queryForObject("""
                SELECT count(*)>=? OR count(*) FILTER(WHERE attempted_at>now()-interval '24 hours')>=?
                FROM platform.mail_attempts WHERE attempted_at>now()-interval '31 days'
                """,Boolean.class,sender.monthly,sender.daily));
        if (full) return null;
        db.update("INSERT INTO platform.mail_attempts(receipt) VALUES (?)",id);
        db.update("UPDATE platform.outbound_mail SET attempts=attempts+1 WHERE id=?",id);
        record(id,"SUBMITTING",180); // An unresolved submission is never taken by a second worker.
        return job.letter();
    }

    /** Keep the owner's status and the charge ledger consistent in one transaction. */
    private void record(UUID id,String state,int delay) {
        db.update("UPDATE platform.outbound_mail SET state=?,due=now()+?*interval '1 second' WHERE id=?",state,delay,id);
        db.update("UPDATE platform.mail_messages SET delivery=? WHERE id=?",state,id);
        if (Set.of("BOUNCED","COMPLAINT","REJECTED").contains(state)) {
            db.update("""
                    INSERT INTO platform.mail_suppressions SELECT recipient_hash,?,now()+interval '90 days'
                    FROM platform.outbound_mail WHERE id=? ON CONFLICT(recipient_hash) DO UPDATE
                    SET reason=excluded.reason,expires_at=excluded.expires_at
                    """,state,id);
        }
    }

    /** Operate on small batches of verified reports before allowing another submission. */
    private void reconcile() {
        db.queryForList("""
                SELECT id FROM platform.outbound_mail WHERE state='SUBMITTING' AND due<now() LIMIT 100 FOR UPDATE
                """,UUID.class).forEach(id->record(id,"UNCERTAIN",0));
        record Report(UUID id,String outcome,String before) {}
        var reports=db.query("""
                SELECT f.receipt,f.outcome,o.state FROM platform.mail_feedback f JOIN platform.outbound_mail o ON o.id=f.receipt
                WHERE o.state<>'SUBMITTING' LIMIT 100 FOR UPDATE OF o,f
                """,(r,i)->new Report(r.getObject(1,UUID.class),r.getString(2),r.getString(3)));
        for (var event:reports) {
            if (Set.of("ACCEPTED","UNCERTAIN","DELIVERED").contains(event.before())
                    || event.before().equals("BOUNCED") && event.outcome().equals("COMPLAINT"))
                record(event.id(),event.outcome(),0);
            db.update("DELETE FROM platform.mail_feedback WHERE receipt=? AND outcome=?",event.id(),event.outcome());
        }
    }

    @Scheduled(fixedDelay=3600000)
    void expire() {
        db.update("DELETE FROM platform.mail_suppressions WHERE expires_at<=now()");
        db.update("""
                DELETE FROM platform.outbound_mail o WHERE created_at<=now()-interval '31 days'
                AND NOT EXISTS (SELECT 1 FROM platform.mail_attempts a WHERE a.receipt=o.id
                    AND a.attempted_at>now()-interval '31 days')
                """); // Charges survive deletion of the private copy for the whole budget window.
    }
}
