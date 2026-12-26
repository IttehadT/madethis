/*
 * A connected client may propose a DNS change. The browser makes the decision.
 * Validate the destination with DnsService before saving a short-lived request.
 * Store only the destination and the identity of the exact grant, claim and zone.
 * A second proposal cannot change an existing approval link.
 * Rebuild the preview from the same claim revision when the owner returns.
 * Approval consumes the request and queues the usual DNS job in one transaction.
 * A cancellation or an expired request never contacts a provider.
 */
package org.madethis.platform.dns;

import java.time.Instant;
import java.util.*;
import org.madethis.platform.auth.AccountSessions;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DnsRequests {
    private final DnsRequestStore requests; // All proposal storage uses the current transaction.
    private final DnsService dns; // Owns the rules for names, targets, quotas and writes.
    private final DnsStore store; // Supplies the active zone's opaque identifier.
    private final AccountSessions sessions; // Rechecks the browser and client independently.
    private final boolean enabled;

    DnsRequests(DnsRequestStore requests, DnsService dns, DnsStore store, AccountSessions sessions,
                org.springframework.core.env.Environment settings) {
        this.requests = requests;
        this.dns = dns;
        this.store = store;
        this.sessions = sessions;
        enabled = settings.getProperty("spring.ai.mcp.server.enabled", Boolean.class, false);
    }

    /** The owner sees exactly one normalized record, or HOSTED for removal. */
    public record Proposal(UUID id, String name, String destination, String effect, Instant expiresAt, boolean simulated) {}

    // The client supplies a single destination. DnsPolicy validates the selected type without fetching any URL.
    private DnsService.Choice choice(String value) {
        if ("HOSTED".equals(value)) return new DnsService.Choice("HOSTED", null); // Remove managed records.
        var target = value.contains(":") ? new DnsPolicy.Target(null, null, value, null)
                : value.matches("[0-9.]+") ? new DnsPolicy.Target(null, value, null, null)
                : new DnsPolicy.Target(value, null, null, null); // A hostname goes through the CNAME policy.
        return new DnsService.Choice("EXTERNAL", target);
    }

    private Proposal describe(UUID id, Instant expiry, DnsService.Preview preview) {
        String destination = preview.records().isEmpty() ? "HOSTED" : preview.records().getFirst().value();
        return new Proposal(id, preview.name(), destination, preview.effect(), expiry, preview.simulated());
    }

    /** The tool can only insert a proposal. It never receives the browser's confirmation proof. */
    @Transactional
    public Proposal request(Member actor, String destination) {
        if (!enabled) throw new DnsService.Refusal("DNS_DISABLED");
        sessions.lockMcp(actor, "dns:request"); // Wait for a racing revoke before reviewing consent.
        var intent = dns.preview(actor, choice(destination)); // Validate the requested record against the active claim.
        var preview = intent.preview(); // The deadline comes from the same five-minute rule as the dashboard.
        if (!requests.save(intent, destination)) throw new DnsService.Refusal("REQUEST_PENDING"); // Never replace a preview under review.
        return describe(preview.previewId(), preview.expiresAt(), preview);
    }

    /** Recreate the displayed values from the original input, with the original deadline. */
    @Transactional
    List<Proposal> review(Member user) {
        if (!enabled || !store.enabled()) return List.of();
        sessions.lockAndCheck(user); // Hold the account stable across both reads.
        return requests.pending(user, null).stream().map(row -> describe(row.id(), row.expiry(),
                dns.preview(user, choice(row.destination())).preview())).toList();
    }

    /** Only a Boolean decision is accepted. No client-supplied replacement target can reach enqueue. */
    @Transactional
    DnsService.Receipt decide(Member user, UUID id, boolean approve) {
        if (!enabled) throw new DnsService.Refusal("DNS_DISABLED");
        boolean recent = sessions.lockAndCheck(user); // Serializes simultaneous dashboard decisions.
        if (approve && !recent) throw new DnsService.Refusal("REAUTH_REQUIRED");
        var row = requests.pending(user, id).orElseThrow(() -> new DnsService.Refusal("REQUEST_UNAVAILABLE"));
        requests.consume(row.id()); // The row lock makes simultaneous approvals wait.
        if (!approve) return null; // Cancellation consumes the row without scheduling anything.

        sessions.lockMcp(new Member(user.owner(), row.connection()), "dns:request"); // Original grant only.
        var requested = choice(row.destination());
        var fresh = dns.preview(user, requested).preview(); // Repeat validation after the human delay.
        var original = new DnsService.Preview(row.id(), fresh.mode(), fresh.name(), fresh.records(),
                fresh.effect(), row.expiry(), fresh.simulated()); // Never extend the time to approve.
        var intent = new DnsService.Intent(user, row.claim(), row.revision(), requested, original);
        return dns.confirm(user, intent, new DnsService.Confirmation(row.id(), true)); // Rollback restores the request on failure.
    }

}
