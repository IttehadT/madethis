/*
 * This is the one path for signup, mailbox changes and password recovery messages.
 * A caller supplies a committed account ID and the network peer seen by the server.
 * PostgreSQL supplies the signup or recovery recipient. A verified session may propose
 * a new mailbox for a separate, browser-bound proof. Every link needs reserved capacity.
 * A transaction makes the reservation and the new token digest succeed together.
 * Once it commits, a working link can leave the process without holding a database lock.
 * The result describes submission only. HTTP handlers must keep account existence private.
 * Never give website visitors or MCP tools a way to choose the message or sender.
 */
package org.madethis.platform.auth; // Only account workflows can call this service.

import java.time.Instant; // Represents a single point on the UTC timeline.
import java.util.ArrayDeque; // Efficiently remove the oldest local rate-limit entries.
import java.util.Locale; // Compare addresses consistently across server languages.
import java.util.UUID; // Random request IDs let operators correlate outcomes safely.
import java.util.regex.Pattern; // Check for one ordinary address before submitting it.

import org.madethis.platform.auth.AccountMailSender.Message; // The in-memory transport contract.
import org.madethis.platform.auth.AccountMailSender.Status; // A fixed list of delivery outcomes.
import org.madethis.platform.auth.AccountTokens.Purpose; // Use the same purpose for both link and quota.
import org.madethis.platform.config.PublicIdentity; // Validated installation domain and brand.
import org.slf4j.LoggerFactory; // Operational logging with only an opaque ID and a fixed status.
import org.springframework.core.env.Environment; // Read the selected run mode once during startup.
import org.springframework.stereotype.Service; // Spring injects this class into account workflows.
import org.springframework.transaction.annotation.Propagation; // NEVER guards against an outer transaction.
import org.springframework.transaction.annotation.Transactional; // Declare the rule on the service entry point.
import org.springframework.transaction.support.TransactionTemplate; // Run just the preparation inside a transaction.
import org.springframework.web.util.HtmlUtils; // Encode configured display text before placing it in HTML.

@Service // Spring creates one instance for the single backend process.
class AccountMailService {
    // A narrow ASCII mailbox syntax also excludes display names, lists and message header characters.
    private static final Pattern ADDRESS = Pattern.compile(
            "[A-Za-z0-9_+%'-]+(?:[.][A-Za-z0-9_+%'-]+)*@" // Separate nonempty local parts with a dot.
            + "(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?[.])+[A-Za-z]{2,63}"); // DNS labels.

    private final AccountMailRepository mail; // Owns queries, locking and durable counters.
    private final AccountTokens tokens; // Issues purpose-bound random secrets.
    private final AccountMailSender sender; // Spring selects either capture or controlled submission.
    private final TransactionTemplate transactions; // Commits before returning from execute().
    private final String from; // The dedicated notification address.
    private final String brand; // The installation name used in both templates.
    private final String origin; // This fixed origin cannot be replaced by an incoming Host header.

    // Keep recent recipients and peers in memory only. The global allowance bounds this queue.
    private record Attempt(String recipient, String peer, Instant time) {}
    private final ArrayDeque<Attempt> recent = new ArrayDeque<>(); // Oldest entry goes first.

    private final AccountRepository users; // Lock the current identity during a mailbox change.
    private final AccessRepository access; // Check fresh authentication inside the same transaction.

    AccountMailService(AccountMailRepository mail, AccountTokens tokens, AccountMailSender sender,
                       AccountRepository users, AccessRepository access,
                       TransactionTemplate transactions, PublicIdentity identity, Environment settings) {
        this.users = users;
        this.access = access;
        this.mail = mail; // Save each dependency in the field of the same name.
        this.tokens = tokens; // The token service joins our transaction.
        this.sender = sender; // Real delivery requires explicit production configuration.
        this.transactions = transactions; // Use the application's database transaction manager.
        from = "accounts@notify." + identity.baseDomain(); // Follow the configured domain automatically.
        brand = identity.brandName(); // PublicIdentity already forbids control characters.
        boolean local = "local".equals(settings.getRequiredProperty("APP_ENV")); // Only local mode allows HTTP.
        boolean nativeRun = "127.0.0.1".equals(settings.getProperty("server.address")); // Distinguish direct and Compose runs.
        origin = local ? (nativeRun ? "http://127.0.0.1:4200" : "http://" + identity.baseDomain() + ":8080")
                : "https://" + identity.baseDomain(); // Production always uses the canonical HTTPS origin.
    }

    /**
     * Call after saving the account. Use the direct peer from the server, never a form field.
     * False covers all skipped or unsuccessful attempts. Never reveal that distinction to a guest.
     */
    @Transactional(propagation = Propagation.NEVER) // An outer transaction would defer commit until after delivery.
    public boolean request(UUID owner, Purpose purpose, String peer) {
        if (!sender.enabled() || peer == null || peer.isBlank() || peer.length() > 64) {
            return false; // Disabled delivery and missing network context consume no allowance.
        }
        // The arrow passes a block of work to Spring. An exception rolls back both database writes.
        Message message = transactions.execute(transaction -> {
            String address = mail.recipient(owner, purpose).orElse(null); // Empty means ineligible.
            if (!validAddress(address)) { // Even an imported row needs the same check.
                return null; // Fail closed even if a malformed address was imported directly into storage.
            }
            UUID id = UUID.randomUUID(); // Generate a fresh opaque identifier for this logical attempt.
            if (!admit(id, purpose, purpose.name() + ":" + address.toLowerCase(Locale.ROOT), peer)) {
                return null; // No capacity means we never create an unusable link.
            }
            String secret = tokens.issue(owner, purpose); // Only the digest goes into the token table.
            return compose(id, address, purpose, secret, false); // Keep the message entirely in process.
        });
        return deliver(message);
    }

    /** A new address receives only a fixed, browser-bound verification request. */
    @Transactional(propagation = Propagation.NEVER)
    public void requestChange(AccountSessions.Member member, String input, String peer) {
        String address = PasswordPolicy.address(input);
        if (!available()) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
        Message message = transactions.execute(tx -> {
            users.lock(member.owner()); // Serialize with reset, unlink and revocation.
            access.requireRecent(member); // The browser must have proved a linked credential recently.
            if (users.verified(address).isPresent()) throw AccountSettings.conflict();
            UUID id = UUID.randomUUID();
            if (!admit(id, Purpose.VERIFY_EMAIL, "VERIFY_EMAIL:" + address.toLowerCase(Locale.ROOT), peer)) {
                throw PasswordPolicy.busy(); // Address changes cannot consume the recovery reserve.
            }
            String proof = tokens.issueChange(member, address); // Bind this target to the original grant.
            return compose(id, address, Purpose.VERIFY_EMAIL, proof, true);
        });
        if (!deliver(message)) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE); // Never claim confirmed delivery.
    }

    private boolean deliver(Message message) {
        if (message == null) return false; // A skipped request has nothing to deliver.

        var receipt = sender.send(message); // The transaction above has committed and released its locks.
        mail.finish(message.requestId(), receipt); // A failed or uncertain attempt stays charged.
        LoggerFactory.getLogger(AccountMailService.class).info("account_mail requestId={} status={}",
                message.requestId(), receipt.status()); // Do not interpolate an exception, address, peer or link.
        return receipt.status() == Status.CAPTURED || receipt.status() == Status.ACCEPTED; // No claim of delivery.
    }

    boolean available() {
        return sender.enabled(); // The HTTP workflow can report an installation-wide outage honestly.
    }

    /** Signup and notification delivery share one bounded ASCII mailbox policy. */
    static boolean validAddress(String address) {
        return address != null && address.length() <= 254 && address.indexOf('@') <= 64
                && ADDRESS.matcher(address).matches(); // Check the entire value, including the domain.
    }

    /** Serialize short-lived checks in this JVM. PostgreSQL owns all limits that must survive restarts. */
    private synchronized boolean admit(UUID id, Purpose purpose, String recipient, String peer) {
        Instant now = Instant.now(); // Use one timestamp for all comparisons in this call.
        while (!recent.isEmpty() && !recent.getFirst().time().isAfter(now.minusSeconds(3600))) {
            recent.removeFirst(); // Drop entries at least one hour old before counting.
        }
        int fromPeer = 0; // Count admitted attempts across all accounts for this network peer.
        for (Attempt attempt : recent) { // Each row represents a successful reservation.
            if (attempt.recipient().equals(recipient) && attempt.time().isAfter(now.minusSeconds(60))) {
                return false; // Even duplicate pending accounts share a one-minute cooldown.
            }
            if (attempt.peer().equals(peer)) fromPeer++; // ++ increments by one for each match.
        }
        if (fromPeer >= 10 || !mail.reserve(id, purpose)) return false; // Short-circuit before SQL on local denial.
        recent.addLast(new Attempt(recipient, peer, now)); // A later rollback can only make this cooldown stricter.
        return true; // The caller still needs to issue the link and commit the reservation.
    }

    /** Fixed templates put secrets after # so browsers omit them from the initial HTTP request. */
    private Message compose(UUID id, String address, Purpose purpose, String secret, boolean change) {
        boolean verify = purpose == Purpose.VERIFY_EMAIL; // Both branches are closed, developer-written text.
        String action = change ? "Confirm your new email" : verify ? "Verify your email" : "Reset your password";
        String subject = action + " for " + brand; // Use only the validated installation name.
        String link = origin + (change ? "/#change-email=" : verify ? "/#verify-email=" : "/#reset-password=") + secret;
        String note = (change ? "Open in the browser that requested the change. " : "")
                + "This link expires in " + (change ? "30 minutes" : purpose.lifetimeText())
                + ". If you did not request this, you can ignore this email."; // Explain safe refusal.
        String text = subject + "\n\n" + link + "\n\n" + note; // Plain text clients receive the full URL.
        String html = "<p>" + HtmlUtils.htmlEscape(subject) + "</p><p><a href=\"" + HtmlUtils.htmlEscape(link)
                + "\">" + action + "</a></p><p>" + note + "</p>"; // No tracking resources or external content.
        return new Message(id, from, address, subject, text, html); // Deliver to exactly one stored address.
    }
}
