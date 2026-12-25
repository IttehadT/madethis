/*
 * A compose request supplies a single recipient, subject and plain text.
 * Only a stored incoming message can supply a reply reference.
 * The review and final submission pass through the same validation.
 * Spring derives From using the account's currently verified alias.
 * A client cannot add transport headers, attachments or extra recipients.
 * The preview has no side effects and reserves no quota.
 * Never format these private values into application logs.
 */
package org.madethis.platform.mail;

import java.util.UUID;
import java.nio.charset.StandardCharsets;
import org.madethis.platform.auth.AccountSessions.Member;
import org.madethis.platform.config.PublicIdentity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import static org.madethis.platform.mail.Mailbox.Problem;

@Service
class Compose {
    private final PublicIdentity site; // Supplies the effective domain for this installation.
    private final Mailbox mailbox;
    private final MailRouting routing;
    private final JdbcTemplate db;

    Compose(PublicIdentity site,Mailbox mailbox,MailRouting routing,JdbcTemplate db) {
        this.site=site;
        this.mailbox=mailbox;
        this.routing=routing;
        this.db=db;
    }

    /** Jackson maps only these fields. Even an otherwise valid draft with extra data fails. */
    record Draft(String to,String subject,String body,UUID replyToMessage) {
        @com.fasterxml.jackson.annotation.JsonAnySetter
        void reject(String field,Object value) { throw new Problem("INVALID_DRAFT"); }
        @Override public String toString() { return "[private draft]"; }
    }

    record Review(String from,String to,long revision) {
        @Override public String toString() { return "[private review]"; }
    }

    /** Validate the exact text that will become the private Sent copy. */
    Mailbox.Text validate(Member member,Draft draft) {
        if (draft==null) throw new Problem("INVALID_DRAFT");
        String to=MailAddress.external(draft.to(),site.baseDomain());
        String subject=draft.subject(),body=draft.body();
        if (subject==null || subject.isBlank() || subject.codePointCount(0,subject.length())>200
                || subject.codePoints().anyMatch(c -> Character.isISOControl(c) || c==0x2028 || c==0x2029))
            throw new Problem("INVALID_SUBJECT"); // A header must never contain another line.
        if (body==null || body.isBlank() || body.indexOf('\0')>=0 || body.getBytes(StandardCharsets.UTF_8).length>65536)
            throw new Problem("INVALID_BODY"); // Count encoded bytes, including newlines.
        String reference=null;
        if (draft.replyToMessage()!=null) {
            var message=mailbox.message(member.owner(),draft.replyToMessage()); // Includes an owner check.
            if (!message.folder().equals("inbox") || !to.equals(message.peer()) && !to.equals(message.replyTo()))
                throw new Problem("INVALID_REPLY");
            // Bind threading to the stored source even when the sender supplied a different Reply-To.
            reference=db.queryForObject("""
                    SELECT m.reference_id FROM platform.mail_messages m
                    JOIN platform.email_aliases a ON a.handle_id=m.alias_id WHERE m.id=? AND a.owner_id=?
                    """,String.class,message.id(),member.owner());
        }
        return new Mailbox.Text(to,null,reference,subject,body,false);
    }

    Review review(Member member,Draft draft) {
        var state=routing.state(member);
        if (!state.enabled() || !state.state().equals("ACTIVE")) throw new Problem("MAIL_DISABLED");
        var text=validate(member,draft);
        return new Review(state.address(),text.peer(),state.revision());
    }
}
