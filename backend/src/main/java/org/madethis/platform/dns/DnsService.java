/*
 * A preview shows the owner the exact records and who must arrange HTTPS.
 * The browser gets a random preview ID. The session keeps the trusted intent.
 * At confirmation we check the grant, expiry, claim identity and revision.
 * Two tabs confirming the same version cannot overwrite each other.
 * Rebuild the records under lock and store the desired action and job together.
 * Returning 202 means PostgreSQL accepted the work. The provider runs later.
 * Keep the owner's applied mode unchanged until a successful readback.
 */
package org.madethis.platform.dns;

import java.time.Instant; // Compare an absolute deadline across requests.
import java.util.List; // A bounded list of exact records.
import java.util.UUID; // Independent preview and claim identifiers.
import org.madethis.platform.auth.AccountSessions; // Lock and recheck the current grant.
import org.madethis.platform.auth.AccountSessions.Member; // Trusted user and grant IDs.
import org.madethis.platform.config.PublicIdentity; // Installation's one canonical domain.
import org.springframework.stereotype.Service; // Spring supplies constructor arguments.
import org.springframework.transaction.annotation.Transactional; // Roll back all writes on rejection.

@Service
public class DnsService {
    private final org.madethis.platform.mail.MailLifecycle mail; // update: Website and mail share the registry.
    private final DnsStore store;
    private final AccountSessions sessions;
    private final PublicIdentity site;

    private final org.madethis.platform.claim.ClaimRepository claims;

    DnsService(DnsStore store, AccountSessions sessions, PublicIdentity site,
               org.madethis.platform.claim.ClaimRepository claims, org.madethis.platform.mail.MailLifecycle mail) {
        this.mail=mail;
        this.claims = claims;
        this.store = store;
        this.sessions = sessions;
        this.site = site;
    }

    public static final class Refusal extends RuntimeException {
        final String code; // Only stable codes leave the service.
        /** The tool boundary can return this policy code without raw provider details. */
        public String reason() { return code; }
        Refusal(String code) { this.code = code; }
    }

    record Choice(String mode, DnsPolicy.Target target) {
        @com.fasterxml.jackson.annotation.JsonAnySetter // Do not silently ignore a forged label or type.
        public void unexpected(String key, Object value) { throw new Refusal("INVALID_DNS"); }
    }
    record Preview(UUID previewId, String mode, String name, List<DnsPolicy.Entry> records,
                   String effect, Instant expiresAt, boolean simulated) {}
    record Intent(Member member, UUID claim, long revision, Choice choice, Preview preview) {} // Session only.
    record Confirmation(UUID previewId, boolean confirmed) {}
    record Receipt(long revision, String state) {}

    private List<DnsPolicy.Entry> validate(DnsStore.Claim claim, Choice choice) {
        if (!store.enabled()) throw new Refusal("DNS_DISABLED");
        if (!claim.status().equals("ACTIVE")) throw new Refusal("HANDLE_LOCKED");
        if (choice != null && "HOSTED".equals(choice.mode()) && choice.target() == null) {
            // update: An already hosted claim needs no withdrawal job. Bound work by existing reservations.
            if (!store.hasJob(claim.id())) throw new Refusal("VERSION_CONFLICT");
            return List.of();
        }
        if (choice == null || !"EXTERNAL".equals(choice.mode())) throw new Refusal("INVALID_DNS");
        if (!store.acceptingExternal()) throw new Refusal("DNS_DISABLED"); // Returning to hosted stays available.
        try {
            return DnsPolicy.records(claim.handle(), site.baseDomain(), choice.target());
        } catch (IllegalArgumentException badTarget) {
            throw new Refusal("INVALID_DNS"); // Avoid echoing invalid user data.
        }
    }

    /** Only the owner sees destinations. Provider identifiers and private credentials stay on the server. */
    record Status(long revision, String action, String state, List<DnsPolicy.Entry> desired,
                  List<DnsPolicy.Entry> observed, int attempts, String error, boolean simulated, boolean enabled) {}

    /** update: MCP can report progress without disclosing record values or provider details. */
    public String connectionState(Member member) { return store.view(member.owner()).state(); }

    Status status(Member member) {
        var view = store.view(member.owner());
        var target = store.decode(view.target());
        List<DnsPolicy.Entry> desired = target==null ? List.of() :
                DnsPolicy.records(view.handle(),site.baseDomain(),target); // Always derive names from this installation.
        String name = view.handle()+"."+site.baseDomain();
        return new Status(view.revision(),view.action(),view.state(),desired,store.observed(view,name),
                view.attempts(),view.error(),store.local(),store.enabled());
    }

    /** Preview has no effect on capacity or public routing. */
    Intent preview(Member member, Choice choice) {
        var claim = store.owned(member.owner(), false); // Only this account's current handle.
        var records = validate(claim, choice);
        String effect = records.isEmpty() ? "Remove managed DNS records. Your hosted page will be unpublished."
                : "The hosted page will be hidden. Attach this name and enable HTTPS at your external host.";
        var preview = new Preview(UUID.randomUUID(), choice.mode(), claim.handle()+"."+site.baseDomain(),
                records, effect, Instant.now().plusSeconds(300), store.local());
        return new Intent(member, claim.id(), claim.revision(), choice, preview);
    }

    /** update: Only claims without provider work or a mailbox can detach immediately. */
    @Transactional
    Receipt release(Member member, String expected, boolean confirmed) {
        if (!sessions.lockAndCheck(member)) throw new Refusal("REAUTH_REQUIRED");
        if (!confirmed || expected==null || org.madethis.platform.claim.HandlePolicy.normalize(expected)
                .filter(expected::equals).isEmpty()) throw new Refusal("CONFIRMATION_REQUIRED");
        var claim = store.owned(member.owner(),true);
        boolean retry = claim.status().equals("CLEANUP") && store.failedCleanup(claim.id(),"RELEASE");
        if (!claim.handle().equals(expected) || (!claim.status().equals("ACTIVE") && !retry))
            throw new Refusal("RELEASE_UNAVAILABLE");
        mail.withdraw(claim.id()); // Deny new delivery before detaching any ownership.
        if (claims.finishRelease(member.owner(),expected,false)) return null; // No provider record or job.
        store.withdraw(claim,"RELEASE");
        return new Receipt(claim.revision()+1,"PENDING"); // Ownership stays attached until verified absence.
    }

    /** Account erasure runs under the owner's lock and must not bypass ordinary withdrawal. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void eraseWebsite(UUID owner) {
        var claim = store.owned(owner, true); // Lock the claim after the user, before the mailbox.
        mail.withdraw(claim.id()); // Cancel queued sends and request provider removal.
        if (claim.status().equals("SUSPENDED")) store.blockForDeletion(claim.id());
        if (claims.finishRelease(owner, claim.handle(), false)) return; // Already safely hosted.
        if (claims.finishRelease(owner, claim.handle(), true)) return; // Cleanup finished first.
        store.withdraw(claim, "RELEASE"); // Keep ownership until both provider checks succeed.
    }

    record Suspension(boolean confirmed, String reason) {}

    /** A recent browser check alone is insufficient. The repository also checks operator-granted ADMIN. */
    @Transactional
    Receipt suspend(Member actor, UUID id, Suspension input) {
        if (!sessions.lockAndCheck(actor)) throw new Refusal("REAUTH_REQUIRED");
        if (!input.confirmed() || input.reason()==null || !List.of("ABUSE","PHISHING","SPAM").contains(input.reason()))
            throw new Refusal("CONFIRMATION_REQUIRED");
        var claim = store.moderation(actor.owner(),id,input.reason()); // Check role before looking up the target.
        boolean withdrawing=mail.withdraw(id);
        store.withdraw(claim,"SUSPEND");
        return withdrawing || store.hasJob(id) ? new Receipt(claim.revision()+1,"PENDING") : null;
    }

    /** One owner transaction covers the active grant, handle, scarce capacity and job. */
    @Transactional
    Receipt confirm(Member member, Intent intent, Confirmation proof) {
        if (intent == null || proof == null || !proof.confirmed() || !intent.member().equals(member)
                || !intent.preview().previewId().equals(proof.previewId())
                || !Instant.now().isBefore(intent.preview().expiresAt())) throw new Refusal("PREVIEW_REQUIRED");
        sessions.lockAndCheck(member); // Fresh password proof is separately required for release.
        var claim = store.owned(member.owner(), true); // Lock after the user row.
        var entries = validate(claim, intent.choice()); // Recheck policy before committing.
        if (!claim.id().equals(intent.claim()) || claim.revision()!=intent.revision()
                || !entries.equals(intent.preview().records())) throw new Refusal("VERSION_CONFLICT");
        store.enqueue(claim, intent.choice().mode(), intent.choice().target(), entries.size());
        return new Receipt(claim.revision()+1, "PENDING"); // The version also identifies this change.
    }
}
