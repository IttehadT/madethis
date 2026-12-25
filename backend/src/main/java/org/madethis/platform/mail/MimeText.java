/*
 * Decode a single bounded MIME message with Jakarta Mail.
 * Treat sender headers and content as untrusted even from a verified route.
 * Prefer plain text, fall back to HTML converted to text without fetching URLs.
 * Never decode attachments, embedded mail or unrelated file formats.
 * Limit nesting, part count, decoded bytes and UTF-8 storage independently.
 * An unreadable message gets an omission notice. Its original can still forward.
 * Use stable fields only for conservative redelivery matching.
 */
package org.madethis.platform.mail;

import jakarta.mail.*; // MIME parts, address headers and in-memory session.
import jakarta.mail.internet.*;
import java.io.*;
import java.nio.charset.*;
import java.security.*;
import java.util.*;
import org.jsoup.Jsoup; // HTML parsing only. No connection to the sender's site.

final class MimeText {
    private String plain,html;
    private boolean omitted;
    private int parts;
    private static final int MAX=65536;
    private static final Session SESSION=parserSession();

    private static Session parserSession() {
        // fix: Read raw UTF-8 headers as well as encoded words before trimming by Unicode code point.
        var options=new Properties();
        options.setProperty("mail.mime.allowutf8","true");
        return Session.getInstance(options); // No transport credentials in the inbound parser.
    }

    static Mailbox.Text parse(String sender,byte[] raw) {
        if (raw.length>2097152) throw new Mailbox.Problem("MAIL_TOO_LARGE");
        String peer=address(sender);
        if (peer==null) peer="Unknown sender"; // Never use an invalid header as a usable reply address.
        var reader=new MimeText();
        try {
            var mail=new MimeMessage(SESSION,new ByteArrayInputStream(raw));
            String subject=Objects.toString(mail.getSubject(),"(No subject)").replaceAll("[\\p{Cntrl}]"," ").strip();
            if (subject.codePointCount(0,subject.length())>200) {
                // fix: A supplementary character uses two Java chars. Cut only at a full character.
                subject=subject.substring(0,subject.offsetByCodePoints(0,199))+"…";
                reader.omitted=true;
            }
            String reply=null;
            if (mail.getHeader("Reply-To")!=null) {
                Address[] values=mail.getReplyTo();
                if (values.length==1 && values[0] instanceof InternetAddress item) reply=address(item.getAddress());
            }
            String ref=mail.getMessageID();
            if (ref==null || !ref.matches("<[a-zA-Z0-9+_.-]{1,160}@[A-Za-z0-9.-]{1,80}>")) ref=null;
            reader.visit(mail,0);
            String body=reader.plain!=null ? reader.plain : reader.html;
            if (body==null) { reader.omitted=true; body=""; }
            return new Mailbox.Text(peer,reply,ref,subject,reader.trim(body),reader.omitted);
        } catch (Exception unreadable) {
            return new Mailbox.Text(peer,null,null,"Message content omitted","",true);
        }
    }

    private static String address(String raw) {
        try { return MailAddress.one(raw); }
        catch (Mailbox.Problem invalid) { return null; }
    }

    private void visit(Part part,int depth) throws Exception {
        if (++parts>32 || depth>6 || Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition()) || part.getFileName()!=null) {
            omitted=true;
            return;
        }
        if (part.isMimeType("multipart/*")) {
            var group=(Multipart)part.getContent();
            if (group.getCount()>32) { omitted=true; return; }
            for (int i=0;i<group.getCount() && parts<=32;i++) visit(group.getBodyPart(i),depth+1);
            return;
        }
        boolean text=part.isMimeType("text/plain");
        if (!text && !part.isMimeType("text/html")) { omitted=true; return; }
        if (text && plain!=null || !text && html!=null) { omitted=true; return; }
        var mime=new ContentType(part.getContentType());
        String charset=Objects.toString(mime.getParameter("charset"),"UTF-8");
        try (var input=part.getInputStream()) {
            byte[] bytes=input.readNBytes(MAX*2+1); // Bound decoded data before HTML parsing.
            if (bytes.length>MAX*2) omitted=true;
            String value=new String(bytes,Charset.forName(MimeUtility.javaCharset(charset))).replace("\u0000","");
            if (text) plain=value;
            else html=Jsoup.parse(value).text(); // Never retain executable HTML or remote content.
        }
    }

    private String trim(String value) {
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length<=MAX) return value;
        omitted=true;
        int end=MAX; // First excluded byte. Walk backward across UTF-8 continuation bytes.
        while ((bytes[end]&0xc0)==0x80) end--; // Do not split a multibyte character.
        return new String(bytes,0,end,StandardCharsets.UTF_8);
    }

    static String fingerprint(Mailbox.Text value) {
        // fix: Two unparseable senders might be different people. Preserve uncertain deliveries.
        if (value.referenceId()==null || value.omitted() || value.peer().equals("Unknown sender")) return null; // Preserve distinct messages when uncertain.
        try {
            String fields=String.join("\u0000",value.peer(),Objects.toString(value.replyTo(),""),value.referenceId(),
                    value.subject(),value.body());
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(fields.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException missing) { throw new IllegalStateException("Required digest unavailable"); }
    }
}
