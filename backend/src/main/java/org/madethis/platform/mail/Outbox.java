/*
 * One intentional send is one transaction, even if two tabs repeat it.
 * The owner comes from Spring. The request key identifies a particular click.
 * We lock the handle and the small shared budget before checking counts.
 * Copy creation, quota reservation and the durable job all commit together.
 * A failed validation rolls back any writes, including capacity pruning.
 * The delivery worker contacts the provider after this transaction commits.
 * Only the private Sent copy contains message text.
 */
package org.madethis.platform.mail;

import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static org.madethis.platform.mail.Mailbox.Problem;

@Service
class Outbox {
    private final Mailbox mailbox;
    private final Compose compose;
    private final MailRouting routing;
    private final JdbcTemplate db;
    private final UserMailSender sender;

    Outbox(Mailbox mailbox,Compose compose,MailRouting routing,JdbcTemplate db,UserMailSender sender) {
        this.mailbox=mailbox;
        this.compose=compose;
        this.routing=routing;
        this.db=db;
        this.sender=sender;
    }

    record Request(Compose.Draft draft,long revision,boolean confirmed,boolean consent) {
        @com.fasterxml.jackson.annotation.JsonAnySetter
        void reject(String name,Object value) { throw new Problem("INVALID_DRAFT"); }
    }
    record Receipt(UUID id,String status) {}

    /** Length prefixes distinguish values even when a message contains unusual punctuation. */
    static String hash(Object... fields) {
        try {
            var digest=MessageDigest.getInstance("SHA-256"); // Standard JDK digest, no plaintext body in the ledger.
            for (var field:fields) {
                String value=Objects.toString(field,"");
                digest.update((value.length()+":"+value).getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException missing) { throw new IllegalStateException("Digest unavailable"); }
    }

    void lockBudget() {
        db.queryForObject("SELECT singleton FROM platform.mail_budget FOR UPDATE",Boolean.class);
    }

    /** A complaint pauses the sender. Multiple bad deliveries pause the service for review. */
    boolean blocked(UUID owner,String recipient) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM platform.mail_suppressions WHERE recipient_hash=? AND expires_at>now())
                    OR count(*) FILTER(WHERE owner_id=? AND state='COMPLAINT')>0
                    OR count(*) FILTER(WHERE owner_id=?)>=2 OR count(*)>=8
                FROM platform.outbound_mail WHERE state IN ('REJECTED','COMPLAINT','BOUNCED')
                AND created_at>now()-interval '31 days'
                """,Boolean.class,recipient,owner,owner));
    }

    /** Count each reservation for 24 hours and 31 days, including cancelled and uncertain work. */
    private void allowance(UUID owner) {
        var full=db.queryForObject("""
                SELECT count(*)>=? OR count(*) FILTER(WHERE created_at>now()-interval '24 hours')>=?
                  OR count(*) FILTER(WHERE owner_id=?)>=30
                  OR count(*) FILTER(WHERE owner_id=? AND created_at>now()-interval '24 hours')>=5
                FROM platform.outbound_mail WHERE created_at>now()-interval '31 days'
                """,Boolean.class,sender.monthly,sender.daily,owner,owner);
        if (Boolean.TRUE.equals(full)) throw new Problem("SEND_LIMIT");
    }

    /** Repeated requests can return the same receipt even after the owner deletes the message. */
    @Transactional
    Receipt queue(Member member,UUID key,Request request) {
        if (key==null || !request.confirmed() || !request.consent() || request.draft()==null)
            throw new Problem("CONFIRMATION_REQUIRED");
        var owner=member.owner();
        var claim=mailbox.claim(owner,true); // A racing release must finish before this check or wait behind us.
        var draft=request.draft();
        String payload=hash(draft.to(),draft.subject(),draft.body(),draft.replyToMessage(),request.revision());
        lockBudget(); // The next statement sees a concurrent sender's committed reservation.
        var prior=db.query("""
                SELECT id,payload_hash,state FROM platform.outbound_mail WHERE owner_id=? AND request_key=?
                """,(rs,i)->{
            if (!payload.equals(rs.getString(2))) throw new Problem("KEY_CONFLICT");
            return new Receipt(rs.getObject(1,UUID.class),rs.getString(3));
        },owner,key);
        if (!prior.isEmpty()) return prior.getFirst();

        var route=routing.state(member);
        if (!route.enabled() || !route.sending()) throw new Problem("SENDING_DISABLED"); // update: Require a ready relay.
        if (!route.state().equals("ACTIVE") || route.revision()!=request.revision()) throw new Problem("MAIL_DISABLED");
        var text=compose.validate(member,draft); // Never trust previous browser validation.
        String recipient=hash(text.peer());
        if (blocked(owner,recipient)) throw new Problem("SEND_BLOCKED");
        // The shared mail budget row is already locked. Simultaneous requests cannot both take the last slot.
        if (!Boolean.TRUE.equals(db.queryForObject("""
                SELECT (SELECT count(*) FROM platform.outbound_mail WHERE state IN ('QUEUED','SUBMITTING'))<max_queue
                FROM platform.controls
                """,Boolean.class))) throw new Problem("SEND_LIMIT");
        allowance(owner);
        var id=mailbox.save(claim.id(),"sent",text).orElseThrow(()->new Problem("MAIL_FULL"));
        db.update("""
                INSERT INTO platform.outbound_mail(id,owner_id,alias_id,revision,message_id,request_key,payload_hash,recipient_hash)
                VALUES (?,?,?,?,?,?,?,?)
                """,id,owner,claim.id(),route.revision(),id,key,payload,recipient);
        return new Receipt(id,"QUEUED"); // 202 means saved and waiting, never proof of delivery.
    }
}
