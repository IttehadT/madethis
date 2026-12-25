/*
 * This adapter owns personal mail submission, separate from account mail.
 * Local mode constructs the same message without opening any network socket.
 * Production requires operator approval, explicit caps and a regional OCI host.
 * Jakarta Mail negotiates authenticated SMTP over mandatory STARTTLS.
 * Credentials never enter the DTO, the client or a provider error response.
 * Before submission a failed connection is safe to retry within limits.
 * A broken connection during submission can hide an acceptance. Stop there.
 */
package org.madethis.platform.mail;

import java.util.*;
import jakarta.mail.*;
import jakarta.mail.internet.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
class UserMailSender {
    enum Outcome { ACCEPTED, TEMPORARY, REJECTED, UNCERTAIN, CANCELLED }
    record Letter(UUID id,String from,String to,String subject,String body,String reference) {
        @Override public String toString() { return "[private submission]"; }
    }

    private final boolean local,ready;
    private final String host,username,password;
    final int daily,monthly;
    private final Session session;

    UserMailSender(Environment env) {
        local="local".equals(env.getProperty("APP_ENV"));
        host=env.getProperty("OCI_SMTP_HOST","");
        username=env.getProperty("OCI_SMTP_USERNAME","");
        password=env.getProperty("OCI_SMTP_PASSWORD","");
        daily=local ? 80 : Math.clamp(env.getProperty("WEBMAIL_DAILY_LIMIT",Integer.class,0),0,80);
        monthly=local ? 2400 : Math.clamp(env.getProperty("WEBMAIL_MONTHLY_LIMIT",Integer.class,0),0,2400);
        ready=local || ("production".equals(env.getProperty("APP_ENV"))
                && "true".equals(env.getProperty("WEBMAIL_SEND_ENABLED"))
                && "true".equals(env.getProperty("WEBMAIL_APPROVED"))
                && host.matches("smtp\\.email\\.[a-z0-9-]{3,48}\\.oci\\.oraclecloud\\.com")
                && daily>0 && monthly>0 && !username.isBlank() && !password.isBlank());

        var properties=new Properties(); // The library must abort when TLS or identity checks fail.
        properties.setProperty("mail.smtp.starttls.enable","true");
        properties.setProperty("mail.smtp.starttls.required","true");
        properties.setProperty("mail.smtp.ssl.checkserveridentity","true");
        properties.setProperty("mail.smtp.auth","true");
        properties.setProperty("mail.smtp.connectiontimeout","4000");
        properties.setProperty("mail.smtp.timeout","8000");
        properties.setProperty("mail.smtp.writetimeout","8000");
        session=Session.getInstance(properties);
    }

    boolean ready() { return ready; }

    /** A repeated SMTP attempt retains the same server-issued threading identity. */
    MimeMessage render(Letter letter) throws MessagingException {
        String domain=letter.from().substring(letter.from().indexOf('@')+1);
        var mail=new MimeMessage(session) {
            @Override protected void updateMessageID() throws MessagingException {
                setHeader("Message-ID","<"+letter.id()+"@"+domain+">");
            }
        };
        mail.setFrom(new InternetAddress(letter.from(),true)); // Also the SMTP envelope default.
        mail.setRecipient(Message.RecipientType.TO,new InternetAddress(letter.to(),true));
        mail.setSubject(letter.subject(),"UTF-8");
        mail.setText(letter.body(),"UTF-8"); // Never interpret the text as HTML.
        if (letter.reference()!=null) {
            mail.setHeader("In-Reply-To",letter.reference()); // Extracted by MimeText from an owned original.
            mail.setHeader("References",letter.reference());
        }
        mail.saveChanges(); // Encode MIME headers before attempting any connection.
        return mail;
    }

    Outcome submit(Letter letter) {
        if (!ready) return Outcome.CANCELLED;
        boolean attempted=false;
        Transport transport=null;
        try {
            var mail=render(letter);
            if (local) return Outcome.ACCEPTED; // The private Sent copy is the only local capture.
            transport=session.getTransport("smtp");
            transport.connect(host,587,username,password);
            attempted=true; // From here on a missing reply is ambiguous.
            transport.sendMessage(mail,mail.getAllRecipients());
            return Outcome.ACCEPTED;
        } catch (AuthenticationFailedException badCredential) {
            return Outcome.CANCELLED;
        } catch (SendFailedException refused) {
            if (refused.getInvalidAddresses()!=null && refused.getInvalidAddresses().length==1)
                return Outcome.REJECTED; // One explicitly invalid recipient, so suppress it.
            if (refused.getValidUnsentAddresses()!=null && refused.getValidUnsentAddresses().length==1
                    && refused instanceof org.eclipse.angus.mail.smtp.SMTPSendFailedException response
                    && response.getReturnCode()/100==4) return Outcome.TEMPORARY;
            return Outcome.UNCERTAIN;
        } catch (MessagingException failure) {
            return attempted ? Outcome.UNCERTAIN : Outcome.TEMPORARY;
        } finally {
            if (transport!=null) try { transport.close(); }
            catch (MessagingException ignored) { /* Closing cannot change a known SMTP decision. */ }
        }
    }
}
