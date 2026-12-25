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
    private final DnsStore store;
    private final AccountSessions sessions;
    private final PublicIdentity site;

    DnsService(DnsStore store, AccountSessions sessions, PublicIdentity site) {
        this.store = store;
        this.sessions = sessions;
        this.site = site;
    }

    static final class Refusal extends RuntimeException {
        final String code; // Only stable codes leave the service.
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
        if (choice != null && "HOSTED".equals(choice.mode()) && choice.target() == null) return List.of();
        if (choice == null || !"EXTERNAL".equals(choice.mode())) throw new Refusal("INVALID_DNS");
        try {
            return DnsPolicy.records(claim.handle(), site.baseDomain(), choice.target());
        } catch (IllegalArgumentException badTarget) {
            throw new Refusal("INVALID_DNS"); // Avoid echoing invalid user data.
        }
    }

    /** Only the owner sees destinations. Provider identifiers and private credentials stay on the server. */
    record Status(long revision, String action, String state, List<DnsPolicy.Entry> desired,
                  List<DnsPolicy.Entry> observed, int attempts, String error, boolean simulated, boolean enabled) {}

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
