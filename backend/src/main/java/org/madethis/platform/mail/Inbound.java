/*
 * An incoming delivery starts with a renewable, event-specific resolution.
 * The signed-in application user has no access to this trusted service path.
 * Verify exact recipient, revision and owner state again on each operation.
 * Lock the current alias so simultaneous retries cannot create multiple copies.
 * Keep storage and forwarding outcomes separate, including skipped ingestion.
 * Return a forwarding permit only to the caller that wins the start transition.
 * An uncertain external outcome must never trigger an automatic second forward.
 */
package org.madethis.platform.mail;

import java.util.*;
import org.madethis.platform.claim.HandlePolicy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static org.madethis.platform.mail.Mailbox.Problem;

@Service
class Inbound {
    private final JdbcTemplate db;
    private final Mailbox mailbox;
    private final MailRouting routing;
    Inbound(JdbcTemplate db,Mailbox mailbox,MailRouting routing) {
        this.db=db;
        this.mailbox=mailbox;
        this.routing=routing;
    }

    record Route(String destination,long revision) {
        @Override public String toString() { return "[private destination]"; }
    }
    record Result(String storage,String forwarding,boolean permit) {}
    private record Active(UUID alias,long revision,String destination) {
        @Override public String toString() { return "[private alias]"; }
    }

    private Active active(String recipient) {
        String key=recipient.split("@",2)[0]; // Only the part before the first @ can be a handle.
        if (!routing.enabled() || HandlePolicy.normalize(key).filter(key::equals).isEmpty()
                || !routing.address(key).equals(recipient)) throw new Problem("INACTIVE");
        // The alias lock also serializes two Workers processing the same recipient.
        var rows=db.query("""
                SELECT a.handle_id,a.revision,a.destination FROM platform.email_aliases a
                JOIN platform.handles h ON a.handle_id=h.id JOIN platform.users u ON u.id=a.owner_id
                WHERE h.handle=? AND a.scope=? AND a.state='ACTIVE' AND a.verified_at IS NOT NULL
                    AND h.status='ACTIVE' AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
                FOR UPDATE OF a
                """,(r,i)->new Active(r.getObject(1,UUID.class),r.getLong(2),r.getString(3)),key,routing.scope());
        if (rows.isEmpty()) throw new Problem("INACTIVE");
        return rows.getFirst();
    }

    /** A retry renews the original short binding without following a destination change. */
    @Transactional
    Route resolve(UUID event,String recipient) {
        var active=active(recipient);
        int changed=db.update("""
                INSERT INTO platform.mail_events(id,alias_id,revision) VALUES (?,?,?)
                ON CONFLICT(id) DO UPDATE SET resolved_until=now()+interval '90 seconds'
                WHERE mail_events.alias_id=excluded.alias_id AND mail_events.revision=excluded.revision
                  AND mail_events.created_at>now()-interval '5 minutes'
                """,event,active.alias(),active.revision());
        if (changed!=1) throw new Problem("STALE_EVENT");
        return new Route(active.destination(),active.revision());
    }

    private Result read(UUID event,Active active,long revision) {
        var rows=db.query("""
                SELECT storage,forwarding FROM platform.mail_events
                WHERE id=? AND alias_id=? AND revision=? AND resolved_until>now() FOR UPDATE
                """,(r,i)->new Result(r.getString(1),r.getString(2),false),event,active.alias(),revision);
        if (rows.isEmpty() || active.revision()!=revision) throw new Problem("STALE_EVENT");
        return rows.getFirst();
    }

    /** Once storage is decided, retrying this event returns the same outcome without another insert. */
    @Transactional
    Result receive(UUID event,String recipient,long revision,String sender,byte[] raw,boolean oversize) {
        var active=active(recipient);
        var previous=read(event,active,revision);
        if (!previous.storage().equals("PENDING")) return previous;
        // update: A short match window covers redelivery without trusting provider transit headers.
        var text=oversize ? null : MimeText.parse(sender,raw);
        String fingerprint=text==null ? null : MimeText.fingerprint(text);
        if (fingerprint!=null) {
            var original=db.queryForList("""
                    SELECT id FROM platform.mail_events WHERE alias_id=? AND revision=? AND fingerprint=?
                      AND created_at>now()-interval '15 minutes' ORDER BY created_at DESC LIMIT 1
                    """,UUID.class,active.alias(),revision,fingerprint);
            if (!original.isEmpty()) {
                db.update("UPDATE platform.mail_events SET storage='DUPLICATE',original=? WHERE id=?",original.getFirst(),event);
                return new Result("DUPLICATE","WAITING",false);
            }
        }
        // Optional.empty() represents a skipped copy. Forwarding still has its own decision.
        var copy=oversize ? Optional.<UUID>empty() : mailbox.save(active.alias(),"inbox",text);
        String outcome=oversize ? "OVERSIZE" : copy.isPresent() ? "STORED" : "FULL";
        db.update("UPDATE platform.mail_events SET storage=?,message_id=?,fingerprint=? WHERE id=?",outcome,copy.orElse(null),fingerprint,event);
        return new Result(outcome,"WAITING",false);
    }

    /** A true permit is valid for a single immediate call to message.forward. */
    @Transactional
    Result status(UUID event,String recipient,long revision,String action) {
        var active=active(recipient);
        Result receipt=read(event,active,revision); // Require a fresh lookup for this exact delivery.
        if (receipt.storage().equals("PENDING")) throw new Problem("STALE_EVENT");
        boolean start="FORWARDING".equals(action);
        if (!start && !Set.of("FORWARDED","FORWARD_FAILED","UNCERTAIN").contains(action)) throw new Problem("INVALID_STATE");

        // update: A second Worker can finish abandoned storage. Only one may start the forward.
        // The alias lock serializes deliveries. Lock the original against the timeout sweep too.
        var id=db.queryForObject("SELECT coalesce(original,id) FROM platform.mail_events WHERE id=?",UUID.class,event);
        var before=db.queryForObject("SELECT forwarding FROM platform.mail_events WHERE id=? FOR UPDATE",String.class,id);
        if (start ? !Set.of("WAITING","FORWARD_FAILED").contains(before) : !"FORWARDING".equals(before)) {
            return new Result(receipt.storage(),before,false); // A lost acknowledgement never grants another send.
        }
        if (!start && !receipt.forwarding().equals("FORWARDING")) throw new Problem("STALE_EVENT");
        db.update("UPDATE platform.mail_events SET forwarding=? WHERE id IN (?,?)",action,id,event);
        db.update("""
                UPDATE platform.mail_messages SET delivery=? WHERE alias_id=? AND id=(
                    SELECT message_id FROM platform.mail_events WHERE id=?)
                """,action,active.alias(),id);
        return new Result(receipt.storage(),action,start);
    }

    /** Recover lost status reports in small batches. Never infer failure from silence. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000)
    @Transactional
    void expire() {
        db.update("""
                WITH changed AS (
                    UPDATE platform.mail_events SET forwarding='UNCERTAIN' WHERE id IN (
                        SELECT id FROM platform.mail_events WHERE forwarding='FORWARDING'
                          AND resolved_until < now()-interval '2 minutes' LIMIT 500 FOR UPDATE SKIP LOCKED)
                    RETURNING message_id
                ) UPDATE platform.mail_messages SET delivery='UNCERTAIN' WHERE id IN (SELECT message_id FROM changed)
                """);
        // The 24-hour event ledger outlives the short comparison window and contains no message body.
        db.update("""
                DELETE FROM platform.mail_events WHERE id IN (
                    SELECT id FROM platform.mail_events WHERE created_at < now()-interval '1 day'
                    ORDER BY created_at LIMIT 1000 FOR UPDATE SKIP LOCKED)
                """);
    }
}
