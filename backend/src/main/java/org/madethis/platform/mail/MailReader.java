/*
 * This service owns the private Inbox and Sent views.
 * Every HTTP request carries a verified Spring session.
 * A UUID identifies the message. The active claim supplies its owner.
 * Lists read metadata only and fetch one extra row for the Next button.
 * The body travels separately when the owner opens a message.
 * A short transaction covers each change to read state or deletion.
 * Expired rows disappear from reads even if the cleanup task is late.
 */
package org.madethis.platform.mail;

import java.util.*;
import java.time.OffsetDateTime;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class MailReader {
    private final JdbcClient db; // Spring binds named parameters separately from SQL.
    private final Mailbox mailbox;
    private final MailRouting routing;
    private final Inbound inbound;

    MailReader(JdbcClient db,Mailbox mailbox,MailRouting routing,Inbound inbound) {
        this.db=db;
        this.mailbox=mailbox;
        this.routing=routing;
        this.inbound=inbound;
    }

    record Row(UUID id,String peer,String subject,OffsetDateTime createdAt,OffsetDateTime readAt,String delivery) {
        @Override public String toString() { return "[mail summary]"; }
    }
    record Page(List<Row> items,boolean more) {}

    /** Only this owner's active claim can select the alias. A folder is a value, never SQL. */
    Page list(Member user,String folder,int page,int size) {
        if (!Set.of("inbox","sent").contains(folder) || page<0 || page>99 || size<1 || size>100)
            throw new Mailbox.Problem("INVALID_PAGE");
        var claim=mailbox.claim(user.owner(),false); // Reject a suspended or unverified owner.
        // Recheck the claim in the list query too. Release could have committed between statements.
        var rows=db.sql("""
                SELECT id,peer,subject,created_at,read_at,delivery FROM platform.mail_messages
                WHERE alias_id=:id AND folder=:folder AND created_at>now()-interval '90 days'
                  AND EXISTS(SELECT 1 FROM platform.handles h JOIN platform.users u ON u.id=h.user_id
                    WHERE h.id=:id AND h.user_id=:owner AND h.status='ACTIVE' AND u.status='ACTIVE'
                      AND u.email_verified_at IS NOT NULL)
                ORDER BY created_at DESC,id DESC LIMIT :take OFFSET :skip
                """).param("id",claim.id()).param("owner",user.owner()).param("folder",folder).param("take",size+1)
                .param("skip",page*size).query(Row.class).list();
        boolean more=rows.size()>size; // A 21st row means another page exists.
        return new Page(more ? rows.subList(0,size) : rows,more);
    }

    Mailbox.Message open(Member user,UUID id) { return mailbox.message(user.owner(),id); }

    @Transactional
    void change(Member user,UUID id,Boolean read,boolean delete) {
        var claim=mailbox.claim(user.owner(),true); // Serialize against claim withdrawal.
        if (!delete && read==null) throw new Mailbox.Problem("INVALID_INPUT");
        // update: The charge survives deletion. Only an unstarted job can be recalled.
        if (delete) db.sql("""
                UPDATE platform.outbound_mail SET state='CANCELLED'
                WHERE message_id=:id AND alias_id=:alias AND state='QUEUED'
                """).param("id",id).param("alias",claim.id()).update();
        String command=delete ? "DELETE FROM platform.mail_messages"
                : "UPDATE platform.mail_messages SET read_at="+(read ? "coalesce(read_at,now())" : "NULL");
        int count=db.sql(command+" WHERE id=:id AND alias_id=:alias AND created_at>now()-interval '90 days'")
                .param("id",id).param("alias",claim.id()).update();
        if (count!=1) throw new Mailbox.Problem("MAIL_NOT_FOUND"); // Same result for missing and foreign IDs.
    }

    /** A bounded batch updates each owner's removal notice in the same transaction. */
    @Scheduled(fixedDelay=60000)
    @Transactional
    void prune() {
        db.sql("""
                WITH expired AS (
                    DELETE FROM platform.mail_messages WHERE id IN (
                        SELECT id FROM platform.mail_messages WHERE created_at<=now()-interval '90 days'
                        ORDER BY created_at LIMIT 500 FOR UPDATE SKIP LOCKED)
                    RETURNING alias_id
                ), totals AS (SELECT alias_id,count(*) AS removed FROM expired GROUP BY alias_id)
                UPDATE platform.email_aliases a SET pruned=a.pruned+t.removed FROM totals t WHERE a.handle_id=t.alias_id
                """).update();
    }

    /** Only local installations can receive this fixed example. Nothing leaves the machine. */
    @Transactional
    void sample(Member user) {
        var route=routing.state(user);
        if (!route.simulated()) throw new Mailbox.Problem("UNAVAILABLE");
        var id=UUID.randomUUID(); // A fresh synthetic delivery has its own replay identity.
        String recipient=route.address();
        long revision=inbound.resolve(id,recipient).revision();
        String mime="Subject: Portfolio feedback\r\nReply-To: team@example.org\r\nMessage-ID: <"+id
                +"@example.org>\r\n\r\nI enjoyed reading about your project.\r\nWhich part did you build first?";
        inbound.receive(id,recipient,revision,"reader@example.org",mime.getBytes(java.nio.charset.StandardCharsets.UTF_8),false);
        inbound.status(id,recipient,revision,"FORWARDING");
        inbound.status(id,recipient,revision,"FORWARDED");
    }
}
