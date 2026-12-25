/*
 * Spring Security keeps the authenticated principal in the server session.
 * The principal contains only the owner ID and a revocable permission ID.
 * A password check runs outside the transaction to free the database connection.
 * We lock the account and compare versions before opening a browser session.
 * This closes the gap if a password reset completed during the expensive check.
 * Login rotates the anonymous cookie ID and invalidates the earlier CSRF proof.
 * Recovery changes the password and removes every old permission atomically.
 */
package org.madethis.platform.auth; // Shared by password and provider sign-in.

import java.util.List; // A regular member starts with no privileged authorities.
import java.util.UUID; // Stable identifiers only.

import jakarta.servlet.http.HttpServletRequest; // Read and rotate the server session.
import jakarta.servlet.http.HttpServletResponse; // Apply Spring's session response policy.
import org.springframework.http.HttpStatus; // Generic unauthorized response.
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken; // Standard authenticated identity.
import org.springframework.security.core.Authentication; // Common type for the current principal.
import org.springframework.security.core.context.SecurityContextHolder; // Authentication for this request.
import org.springframework.security.web.context.HttpSessionSecurityContextRepository; // Save context for the next request.
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository; // Remove anonymous CSRF state.
import org.springframework.stereotype.Service; // Central session lifecycle.
import org.springframework.transaction.support.TransactionTemplate; // Explicit boundaries around account changes.
import org.springframework.web.server.ResponseStatusException; // Controlled failure status.

@Service
public class AccountSessions {
    public record Member(UUID owner, UUID grant) {} // No email, password, role or raw session cookie.
    private final AccountSettings accountSettings; // Handles explicit linking and provider reauthentication.

    private final AccountRepository users; // Owner data.
    private final AccessRepository access; // Durable revocation.
    private final AccountTokens tokens; // Single-use recovery proof.
    private final PasswordPolicy passwords; // Bounded work and input validation.
    private final TransactionTemplate transactions; // Keep hashing outside database locks.

    private final java.util.Optional<LocalAuthorization> providers; // Empty in production.
    private final boolean signup; // Respect the admission switch on new provider accounts.

    AccountSessions(AccountRepository users, AccessRepository access, AccountTokens tokens,
                    PasswordPolicy passwords, TransactionTemplate transactions,
                    java.util.Optional<LocalAuthorization> providers, org.springframework.core.env.Environment settings,
                    AccountSettings accountSettings) {
        this.accountSettings = accountSettings;
        this.providers = providers;
        this.signup = settings.getProperty("SIGNUP_ENABLED", Boolean.class, true);
        this.users = users;
        this.access = access;
        this.tokens = tokens;
        this.passwords = passwords;
        this.transactions = transactions;
    }

    static ResponseStatusException denied() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED); // Same outcome for all failed credentials.
    }

    void login(String address, String raw, HttpServletRequest request, HttpServletResponse response) {
        passwords.admit(request.getRemoteAddr()); // Count successful and unsuccessful password work.
        var found = users.login(PasswordPolicy.address(address)); // Only an active account qualifies.
        if (!passwords.matches(raw, found.map(AccountRepository.Login::passwordHash).orElse(null))) throw denied();
        establish(found.orElseThrow(AccountSessions::denied), "password", request, response);
    }

    /** Called only after validating an account credential. Save a new, least-privileged principal. */
    void establish(AccountRepository.Login candidate, String method, HttpServletRequest request, HttpServletResponse response) {
        var previous = SecurityContextHolder.getContext().getAuthentication(); // A previous signed-in account may exist.
        Member member = transactions.execute(tx -> {
            var locked = users.lock(candidate.id()); // Recheck status and serialize with password changes.
            if (locked.version() != candidate.version()) throw denied(); // Reject stale credential checks.
            close(previous); // Remove any old permission attached to this same browser.
            return new Member(locked.id(), access.open(locked.id(), method));
        });
        request.changeSessionId(); // Preserve the session but rotate the value known before login.
        new HttpSessionCsrfTokenRepository().saveToken(null, request, response); // Require a fresh proof next time.
        var context = SecurityContextHolder.createEmptyContext(); // Never mutate an earlier request's context.
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(member, null, List.of()));
        SecurityContextHolder.setContext(context); // Authenticated for this request.
        new HttpSessionSecurityContextRepository().saveContext(context, request, response); // And future requests.
    }

    /** The security filter calls this on each authenticated request, including settings reads. */
    public boolean live(Authentication authentication) {
        return authentication != null && authentication.getPrincipal() instanceof Member member && access.touch(member);
    }

    /** Logout also removes the permission so it disappears from the user's session list. */
    public void close(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof Member member) {
            access.remove(member.owner(), member.grant()); // Both IDs came from the authenticated context.
        }
    }

    List<String> availableProviders() {
        return providers.isPresent() ? List.of("github", "google") : List.of(); // Hide disabled methods.
    }

    LocalAuthorization.Challenge begin(String provider, String action, boolean alternate, Member member, HttpServletRequest request) {
        passwords.admit(request.getRemoteAddr()); // Bound pending authorizations as well as password work.
        if (member != null && !access.touch(member)) member = null; // A stale grant cannot authorize a link.
        if ("link".equals(action) && member != null) access.requireRecent(member);
        return providers.orElseThrow(AccountSessions::denied).begin(provider, action, alternate, member, request);
    }

    void finish(LocalAuthorization.Reply reply, Member member, HttpServletRequest request, HttpServletResponse response) {
        if (member != null && !access.touch(member)) member = null; // Reject a grant revoked during approval.
        var proof = providers.orElseThrow(AccountSessions::denied).finish(reply, member, request);
        if (proof == null) return; // The visitor declined the simulated consent prompt.
        if (!"login".equals(proof.action())) {
            accountSettings.provider(proof); // Never replace a session during a link or credential recheck.
            return;
        }
        var candidate = transactions.execute(tx -> users.providerAccount(proof, signup));
        establish(candidate, proof.provider(), request, response); // Same session rotation and grant as password login.
    }

    void reset(String proof, String raw, String peer) {
        passwords.admit(peer); // Protect the costly encoding operation.
        String encoded = passwords.encode(raw); // Validate before the one-use change.
        transactions.executeWithoutResult(tx -> {
            UUID owner = tokens.consume(proof, AccountTokens.Purpose.RESET_PASSWORD)
                    .orElseThrow(PasswordPolicy::invalid); // Do not disclose the reason a proof failed.
            users.reset(owner, encoded); // Increment the version before any new login can finish.
            users.invalidateLinks(owner); // Retire other outstanding recovery links.
            access.revokeAll(owner); // A rollback restores both credentials and access rights.
        });
    }

    /**
     * Lock the active owner, then refresh the matching live grant inside the caller's transaction.
     * Return whether this particular browser has proved an existing credential in the last five minutes.
     */
    @org.springframework.transaction.annotation.Transactional(
            propagation = org.springframework.transaction.annotation.Propagation.MANDATORY) // Never release the lock early.
    public boolean lockAndCheck(Member member) {
        accountSettings.checked(member); // Same lock order as password changes and grant revocations.
        return access.recent(member); // A normal login alone does not unlock a destructive action.
    }

    /** A caller must already have a transaction. Keep the account lock through the entire write. */
    @org.springframework.transaction.annotation.Transactional(
            propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockMcp(Member member, String scope) {
        users.lock(member.owner()); // Same lock order as browser writes and revocation.
        if (!access.touchMcp(member, scope)) throw denied(); // A browser grant cannot satisfy this check.
    }
}
