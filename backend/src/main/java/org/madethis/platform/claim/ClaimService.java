/*
 * This service combines handle policy with the current database state.
 * The web controller deals only with the incoming HTTP request.
 * A future authenticated MCP tool can ask the same service about a label.
 * update: Search rejects invalid suggestions early. Writes recheck a live session inside the transaction.
 * update: Search carries three public fields. A claim uses an authenticated account.
 * The caller cannot infer who owns an unavailable name or why it is blocked.
 * Availability is advisory and gives the caller no rights over the name.
 */
package org.madethis.platform.claim; // Group the public rules with their storage.

import java.time.OffsetDateTime; // Report the optional cooldown deadline in the dashboard.
import org.madethis.platform.auth.AccountSessions; // Validate session grants inside the transaction.
import org.madethis.platform.auth.AccountSessions.Member; // Authorized principal supplied by Spring.
import java.util.UUID; // Account identity, independent of any user-proposed spelling.
import org.madethis.platform.config.PublicIdentity; // Trusted source for website links.
import org.springframework.transaction.annotation.Transactional; // Group database changes into one unit.
import org.springframework.stereotype.Service; // Mark a reusable business operation.

@Service // Spring injects the repository into the constructor below.
public class ClaimService {
    private final PublicIdentity site; // Installation metadata, never a request header.
    private final ClaimRepository names; // The only SQL collaborator for search.

    private final AccountSessions accounts; // The account feature owns identity and reauthentication.

    ClaimService(ClaimRepository names, PublicIdentity site, AccountSessions accounts) {
        this.accounts = accounts; // Never inspect passwords or session cookies in this feature.
        this.site = site; // Use this installation's effective base domain.
        this.names = names; // this refers to the service object being constructed.
    }

    /** A record groups immutable fields. An invalid suggestion has no canonical handle. */
    public record Availability(boolean valid, String handle, boolean available) {}

    /** Check one raw suggestion without reserving anything or returning private data. */
    public Availability search(String input) {
        var key = HandlePolicy.normalize(input); // Optional contains a key only if policy accepted it.
        if (key.isEmpty()) return new Availability(false, null, false); // Never echo malformed input.
        String label = key.orElseThrow(); // The guard above established that a key exists.
        return new Availability(true, label, names.available(label)); // Take a single point-in-time reading.
    }

    /** Read-only website information. The URL is derived and never written to the registry. */
    public record Website(String handle, String publicUrl, String desiredMode, String appliedMode, boolean published) {}

    /** Expected policy outcomes. No exception message contains the supplied name or account details. */
    static final class Rejected extends RuntimeException {
        final String code; // A stable machine-readable reason for the caller.

        Rejected(String code) {
            this.code = code; // The controller maps this to a safe HTTP problem.
        }
    }

    /**
     * Claim for the authenticated owner. A policy failure counts as an attempt.
     * Unexpected database failures roll back the entire transaction, including that attempt.
     */
    @Transactional(noRollbackFor = Rejected.class) // Commit the budget even on a normal refusal.
    public Website claim(Member member, String input) {
        accounts.lockAndCheck(member); // Recheck revocation after locking this account. A claim needs no second proof.
        UUID owner = member.owner(); // Always from the authenticated principal.
        if (!names.admit(owner)) {
            // A cooldown applies to every candidate, even when the hourly allowance is unused.
            throw new Rejected(names.current(owner).claimAfter() == null ? "CLAIM_LIMIT" : "CLAIM_COOLDOWN");
        }
        var key = HandlePolicy.normalize(input).orElseThrow(() -> new Rejected("INVALID_HANDLE")); // Recheck every write.
        if (!names.insert(owner, key)) { // A prior search may already be stale.
            throw new Rejected(names.current(owner).handle() != null ? "ALREADY_CLAIMED" : "HANDLE_TAKEN");
        }
        return website(key, "HOSTED", "HOSTED"); // The new address has no published snapshot.
    }

    private Website website(String key, String desired, String applied) {
        String url = "https://" + key + "." + site.baseDomain(); // Never accept a URL from a form.
        return new Website(key, url, desired, applied, false); // Publication requires the later snapshot workflow.
    }

    /** A signed-in member always gets a dashboard. A null website means no current claim. */
    public record Dashboard(Website website, String status, OffsetDateTime claimAfter) {}

    /** Only the authenticated owner can see their own mode and publication state. */
    public Dashboard dashboard(UUID owner) {
        var row = names.current(owner); // Read the handle and cooldown in the same snapshot.
        Website site = row.handle() == null ? null : website(row.handle(), row.desiredMode(), row.appliedMode());
        return new Dashboard(site, row.status(), row.claimAfter()); // Never expose a previous owner's name.
    }

    /** A validated single-label host can show a neutral page only while hosting is active. */
    boolean hosted(String key) {
        return names.hosted(key); // One indexed query. No lifetime or ownership information is published.
    }

    /**
     * Require an explicit, exact-name confirmation and a fresh proof in this same session.
     * All failures roll back. A successful return means both 30-day restrictions have committed on return to MVC.
     */
    @Transactional // Keep account eligibility, grant check and the two deadlines together.
    public void release(Member member, String expected, boolean confirmed) {
        if (!accounts.lockAndCheck(member)) throw new Rejected("REAUTH_REQUIRED"); // Five minutes, server time.
        if (!confirmed || expected == null || HandlePolicy.normalize(expected).filter(expected::equals).isEmpty()) {
            throw new Rejected("CONFIRMATION_REQUIRED"); // No missing, padded or mixed-case confirmation.
        }
        if (!names.releaseHosted(member.owner(), expected)) throw new Rejected("RELEASE_UNAVAILABLE");
    }
}
