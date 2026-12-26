/*
 * This repository keeps private text behind one claim and its current account.
 * Always select by owner before returning a message, even for a known UUID.
 * Writes lock the alias row first. Two deliveries cannot both spend one slot.
 * The stored byte total includes the subject and addresses as well as the body.
 * A full inbox can discard an older copy, but never a send awaiting submission.
 * Every read observes the retention deadline even before scheduled pruning.
 * Use opaque failures so provider content and addresses never become API errors.
 */
package org.madethis.platform.mail;

import java.time.OffsetDateTime; // SQL timestamps represent instants.
import java.util.*; // UUID keys and bounded result lists.
import org.springframework.jdbc.core.simple.JdbcClient; // Bind untrusted values separately from SQL.
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*; // Require an enclosing service transaction for writes.

@Repository
class Mailbox {
    private final JdbcClient db;
    Mailbox(JdbcClient db) { this.db = db; }

    static class Problem extends RuntimeException {
        final String code; // A stable code is safe to display without the rejected input.
        Problem(String code) { super(code); this.code = code; }
    }

    /** The API never needs the provider's IDs or lease token. */
    record Claim(UUID id, String handle, String status, boolean mailUsed) {}
    record Usage(int messages, long bytes, long pruned) {}
    record Text(String peer, String replyTo, String referenceId, String subject, String body, boolean omitted) {
        @Override public String toString() { return "[private message]"; } // Keep debugger/log strings private.
    }
    record Message(UUID id,String folder,String peer,String replyTo,String subject,String body,boolean omitted,
                   OffsetDateTime createdAt,OffsetDateTime readAt,String delivery) {
        @Override public String toString() { return "[private mail]"; }
    }

    Claim claim(UUID owner, boolean lock) {
        // Account status and claim status are independent. Both must still permit access.
        return db.sql("""
                SELECT h.id,h.handle,h.status,h.mail_used FROM platform.handles h
                JOIN platform.users u ON u.id=h.user_id
                WHERE u.id=:owner AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL AND h.status='ACTIVE'
                """+(lock ? " FOR UPDATE OF h" : "")).param("owner",owner).query(Claim.class).optional()
                .orElseThrow(() -> new Problem("NO_HANDLE"));
    }

    Message message(UUID owner, UUID id) {
        // Missing, expired and someone else's rows all produce the same result.
        return db.sql("""
                SELECT m.id,folder,peer,reply_to,subject,body,omitted,m.created_at,read_at,delivery
                FROM platform.mail_messages m JOIN platform.email_aliases a ON a.handle_id=m.alias_id
                JOIN platform.handles h ON h.id=a.handle_id JOIN platform.users u ON u.id=h.user_id
                WHERE m.id=:id AND a.owner_id=:owner AND h.status='ACTIVE' AND u.status='ACTIVE'
                  AND u.email_verified_at IS NOT NULL AND m.created_at>now()-interval '90 days'
                """).param("id",id).param("owner",owner).query(Message.class).optional()
                .orElseThrow(() -> new Problem("MAIL_NOT_FOUND"));
    }

    Usage usage(UUID alias) {
        return db.sql("""
                SELECT count(m.id)::int AS messages,coalesce(sum(m.bytes),0) AS bytes,coalesce(max(a.pruned),0) AS pruned
                FROM platform.email_aliases a LEFT JOIN platform.mail_messages m ON m.alias_id=a.handle_id
                AND m.created_at>now()-interval '90 days' WHERE a.handle_id=:id
                """).param("id",alias).query(Usage.class).single();
    }

    /** Store a bounded copy. Empty means queued mail occupies every available slot. */
    @Transactional(propagation=Propagation.MANDATORY)
    Optional<UUID> save(UUID alias, String folder, Text text) {
        // Stop new storage before pruning anything. Existing mail remains readable.
        if (!db.sql("SELECT used_bytes<max_bytes FROM platform.capacity").query(Boolean.class).single())
            return Optional.empty();
        db.sql("SELECT handle_id FROM platform.email_aliases WHERE handle_id=:id FOR UPDATE")
                .param("id",alias).query(UUID.class).single(); // Serialize both folders on the same row.
        int size = java.util.stream.Stream.of(text.peer(),text.subject(),text.body(),text.replyTo(),text.referenceId())
                .filter(Objects::nonNull).mapToInt(s -> s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).sum();
        if (text.body().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>65536) throw new Problem("MAIL_TOO_LARGE");
        var usage = usage(alias);
        long bytes = usage.bytes()+size;
        int count = usage.messages()+1;
        if (count>100 || bytes>5242880) {
            // Plan every eviction before deleting anything, so a failed reservation loses no existing mail.
            record Old(UUID id,int bytes) {}
            var candidates = db.sql("""
                    SELECT id,bytes FROM platform.mail_messages WHERE alias_id=:id
                    AND delivery NOT IN ('QUEUED','SUBMITTING','FORWARDING') AND created_at>now()-interval '90 days'
                    ORDER BY created_at,id LIMIT 100 FOR UPDATE
                    """).param("id",alias).query(Old.class).list();
            var remove = new ArrayList<UUID>();
            for (var row : candidates) {
                remove.add(row.id());
                bytes -= row.bytes();
                if (--count<=100 && bytes<=5242880) break;
            }
            if (count>100 || bytes>5242880) return Optional.empty();
            db.sql("DELETE FROM platform.mail_messages WHERE alias_id=:id AND id IN (:items)")
                    .param("id",alias).param("items",remove).update();
            db.sql("UPDATE platform.email_aliases SET pruned=pruned+:total WHERE handle_id=:id")
                    .param("id",alias).param("total",remove.size()).update();
        }
        return db.sql("""
                INSERT INTO platform.mail_messages(alias_id,folder,peer,reply_to,reference_id,subject,body,omitted,delivery,read_at)
                VALUES (:id,:folder,:peer,:reply,:ref,:subject,:body,:omitted,:state,
                    CASE WHEN :folder='sent' THEN now() END) RETURNING id
                """).param("id",alias).param("folder",folder).param("peer",text.peer()).param("reply",text.replyTo())
                .param("ref",text.referenceId()).param("subject",text.subject()).param("body",text.body())
                .param("omitted",text.omitted()).param("state",folder.equals("sent") ? "QUEUED" : "RECEIVED")
                .query(UUID.class).optional();
    }
}
