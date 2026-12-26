/*
 * The browser can nominate an inbox, then explicitly activate a verified one.
 * Each decision locks the signed-in user and their current claim in that order.
 * Another transaction cannot reserve the same address or spend the last slot.
 * Store desired work first. A separate worker talks to the routing provider.
 * Revisions belong to mail alone, so changing a website never breaks a mailbox.
 * A disabled alias stays bound to its owner until the entire claim is released.
 * Only the simulated adapter accepts a local demonstration of verification.
 */
package org.madethis.platform.mail;

import java.util.*;
import java.nio.charset.StandardCharsets;
import org.madethis.platform.auth.AccountSessions;
import org.madethis.platform.auth.AccountSessions.Member;
import org.madethis.platform.config.PublicIdentity;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static org.madethis.platform.mail.Mailbox.Problem;

@Service // Spring constructs one service and wraps its transactional methods.
class MailRouting {
    private final JdbcTemplate db;
    private final Mailbox mailbox;
    private final AccountSessions sessions;
    private final PublicIdentity site;
    private final RoutingProvider provider;
    private final MailLifecycle lifecycle;
    private final UserMailSender sender;
    private final boolean local,enabled;
    private final UUID scope; // An installation identifier keeps test data out of a live zone.

    MailRouting(JdbcTemplate db,Mailbox mailbox,AccountSessions sessions,PublicIdentity site,
                RoutingProvider provider,UserMailSender sender,MailLifecycle lifecycle,Environment env) {
        this.db=db;
        this.mailbox=mailbox;
        this.sessions=sessions;
        this.site=site;
        this.provider=provider;
        this.sender=sender;
        this.lifecycle=lifecycle;
        local="local".equals(env.getProperty("APP_ENV"));
        enabled=local || "true".equals(env.getProperty("EMAIL_ROUTING_ENABLED"));
        String region = local ? "local" : env.getProperty("CF_ACCOUNT_ID")+"/"+env.getProperty("CF_ZONE_ID");
        scope=UUID.nameUUIDFromBytes((region+"/"+site.baseDomain()).getBytes(StandardCharsets.UTF_8));
    }
    boolean enabled() { return enabled; }
    boolean sending() {
        return sender.ready() && Boolean.TRUE.equals(db.queryForObject(
                "SELECT NOT hold_send FROM platform.controls", Boolean.class)); // Recheck before each handoff.
    }
    private boolean acceptingAliases() {
        return Boolean.TRUE.equals(db.queryForObject("SELECT NOT hold_alias FROM platform.controls", Boolean.class));
    }
    UUID scope() { return scope; }
    String address(String key) { return key+"@"+site.baseDomain(); }

    record State(String address,String state,String destination,long revision,boolean simulated,boolean enabled,
                 boolean sending,boolean invited,boolean mailUsed,Mailbox.Usage usage) {
        @Override public String toString() { return "[private mailbox]"; }
    }
    record Confirmation(long revision,boolean confirmed) {}

    State state(Member member) {
        var claim=mailbox.claim(member.owner(),false);
        var usage=mailbox.usage(claim.id());
        return db.query("""
                SELECT state,destination,revision,scope,destination_id FROM platform.email_aliases WHERE owner_id=? AND handle_id=?
                """,rs -> {
            if (!rs.next()) return new State(address(claim.handle()),"DISABLED",null,0,local,enabled,sending(),false,claim.mailUsed(),usage);
            if (!scope.equals(rs.getObject(4))) throw new Problem("ROUTING_UNAVAILABLE");
            return new State(address(claim.handle()),rs.getString(1),rs.getString(2),rs.getLong(3),
                    local,enabled,sending(),rs.getString(5)!=null,claim.mailUsed(),usage);
        },member.owner(),claim.id());
    }

    private Mailbox.Claim checked(Member member) {
        if (!sessions.lockAndCheck(member)) throw new Problem("REAUTH_REQUIRED");
        return mailbox.claim(member.owner(),true);
    }

    /** Reserve one rule and one destination together. Only provider observation can grant READY. */
    @Transactional
    void begin(Member member,String raw) {
        var claim=checked(member);
        if (!enabled || !acceptingAliases()) throw new Problem("ROUTING_UNAVAILABLE");
        String to=MailAddress.external(raw,site.baseDomain());
        // PostgreSQL's FOR UPDATE waits behind another reservation on this installation.
        // A missing or stale inventory yields -1, so an outage cannot grant a slot.
        var cap=db.query("""
                SELECT capacity FROM platform.routing_capacity WHERE scope=? AND inspected_at>now()-interval '5 minutes'
                FOR UPDATE
                """,rs -> rs.next() ? rs.getInt(1) : -1,scope);
        if (cap<0) throw new Problem("ROUTING_UNAVAILABLE");
        if (db.queryForObject("SELECT count(*) FROM platform.email_aliases WHERE state<>'DISABLED'",Integer.class)>=cap)
            throw new Problem("MAIL_CAPACITY");
        // Keep invitations on their own daily allowance. Even abandoned attempts cost a slot.
        db.update("DELETE FROM platform.mail_verifications WHERE requested_at<now()-interval '24 hours'");
        if (db.queryForObject("SELECT count(*) FROM platform.mail_verifications WHERE owner_id=?",Integer.class,member.owner())>=3
                || db.queryForObject("SELECT count(*) FROM platform.mail_verifications",Integer.class)>=100)
            throw new Problem("VERIFICATION_LIMIT");
        if (Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM platform.email_aliases WHERE lower(destination)=?)",
                Boolean.class,to))) throw new Problem("ROUTE_CONFLICT");
        // ON CONFLICT can reuse only this owner's disabled row. Increment its revision to
        // invalidate old activation buttons, provider tasks and Worker resolutions.
        int writes=db.update("""
                INSERT INTO platform.email_aliases(handle_id,owner_id,destination,scope,operation)
                VALUES (?,?,?,?,'VERIFY') ON CONFLICT (handle_id) DO UPDATE
                SET destination=excluded.destination,state='VERIFYING',operation='VERIFY',attempted=false,
                    revision=email_aliases.revision+1,attempts=0,started_at=now(),due=now()
                WHERE email_aliases.state='DISABLED' AND email_aliases.scope=excluded.scope
                """,claim.id(),member.owner(),to,scope);
        if (writes!=1) throw new Problem("ROUTE_CONFLICT");
        db.update("INSERT INTO platform.mail_verifications(owner_id) VALUES (?)",member.owner());
    }

    /** A matching revision and a verified destination are both necessary to activate. */
    @Transactional
    void decide(Member member,Confirmation input,boolean activate) {
        var claim=checked(member);
        if (activate && !acceptingAliases()) throw new Problem("ROUTING_UNAVAILABLE"); // Withdrawal always survives a hold.
        if (!enabled || !input.confirmed()) throw new Problem("CONFIRMATION_REQUIRED");
        int count=db.update("""
                UPDATE platform.email_aliases SET state=?,operation=?,revision=revision+1,attempts=0,due=now()
                WHERE handle_id=? AND scope=? AND revision=? AND state<>'DISABLED'
                AND (NOT ? OR (state='READY' AND verified_at IS NOT NULL AND destination_id IS NOT NULL))
                """,activate ? "ACTIVATING":"DISABLING",activate ? "ACTIVATE":"REMOVE",
                claim.id(),scope,input.revision(),activate);
        if (count!=1) throw new Problem("ROUTE_CONFLICT");
        if (!activate) lifecycle.cancel(claim.id()); // update: Re-enabling cannot revive old sends.
    }

    @Transactional
    void simulate(Member member) {
        if (!local) throw new Problem("UNAVAILABLE");
        var claim=checked(member);
        var ids=db.queryForList("""
                SELECT destination_id FROM platform.email_aliases WHERE handle_id=? AND scope=?
                AND state='VERIFYING' AND destination_id IS NOT NULL FOR UPDATE
                """,String.class,claim.id(),scope);
        if (ids.isEmpty()) throw new Problem("ROUTE_CONFLICT");
        provider.simulate(ids.getFirst()); // Use the stored provider ID. The browser cannot nominate another inbox. // Local SQL only. Live verification must happen at the provider.
        db.update("UPDATE platform.email_aliases SET due=now() WHERE handle_id=?",claim.id());
    }
}
