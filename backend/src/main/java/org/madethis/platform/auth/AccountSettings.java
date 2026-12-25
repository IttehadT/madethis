/*
 * Every settings action takes the authenticated Spring principal as its owner.
 * A recent recheck of an existing credential unlocks changes for five minutes.
 * An account row lock serializes linking, removal and email changes for one owner.
 * This prevents simultaneous removals from deleting both remaining sign-in methods.
 * A confirmed new mailbox replaces the previous address and invalidates old links.
 * Revoking another browser deletes its grant and any pending change it initiated.
 * The response deliberately omits password hashes, subject IDs and cookie values.
 */
package org.madethis.platform.auth; // One set of settings rules for every sign-in method.

import java.util.List; // Bounded lists for the settings response.
import java.util.UUID; // Only revocation handles are exposed.
import org.madethis.platform.auth.AccountSessions.Member; // Trusted owner and browser grant.
import org.springframework.http.HttpStatus; // Controlled conflict responses.
import org.springframework.stereotype.Service; // Spring's application layer.
import org.springframework.transaction.support.TransactionTemplate; // Keep password work outside row locks.
import org.springframework.web.server.ResponseStatusException; // Safe public error without personal data.

@Service
class AccountSettings {
    record Profile(String email, boolean password, boolean recent, List<String> methods,
                   List<AccessRepository.Device> devices) {} // A snapshot of the current owner's choices.
    private final AccountRepository users; // Owner and provider records.
    private final AccessRepository access; // Current proofs and grants.
    private final PasswordPolicy passwords; // Compare credentials with bounded work.
    private final AccountTokens tokens; // Read a one-use change proof.
    private final AccountMailService mail; // The only sender allowed to issue the new link.
    private final TransactionTemplate transactions; // Roll back all security changes together.

    AccountSettings(AccountRepository users, AccessRepository access, PasswordPolicy passwords,
                    AccountTokens tokens, AccountMailService mail, TransactionTemplate transactions) {
        this.users = users;
        this.access = access;
        this.passwords = passwords;
        this.tokens = tokens;
        this.mail = mail;
        this.transactions = transactions;
    }

    static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT); // No other owner's information in the result.
    }

    // update: AccountSessions reuses this check inside other authenticated write transactions.
    AccountRepository.Login checked(Member member) {
        if (member == null) throw AccountSessions.denied();
        var account = users.lock(member.owner()); // Always lock the owner before a grant in settings transactions.
        if (!access.touch(member)) throw AccountSessions.denied(); // Recheck after waiting on another mutation.
        return account;
    }

    Profile profile(Member member) {
        return transactions.execute(tx -> {
            var user = checked(member); // All fields belong to this same authenticated account.
            return new Profile(user.email(), user.passwordHash() != null, access.recent(member),
                    users.methods(user.id()), access.devices(member));
        });
    }

    void reauthenticate(Member member, String password, String peer) {
        passwords.admit(peer); // Apply the same limits as an ordinary password login.
        var user = users.active(member.owner()); // Hash comparison happens without a database lock.
        if (!passwords.matches(password, user.passwordHash())) throw AccountSessions.denied();
        transactions.executeWithoutResult(tx -> {
            if (checked(member).version() != user.version()) throw AccountSessions.denied();
            access.markRecent(member); // Only this particular browser receives the temporary permission.
        });
    }

    void provider(LocalAuthorization.Identity proof) {
        transactions.executeWithoutResult(tx -> {
            Member member = proof.member(); // Intent and principal came from the saved authorization request.
            var user = checked(member);
            var existing = users.identity(proof.provider(), proof.subject()); // Never infer a link by email.
            if ("reauth".equals(proof.action())) {
                if (existing.isEmpty() || !existing.get().equals(user.id())) throw AccountSessions.denied();
                access.markRecent(member); // Rechecking a linked provider proves access to this account.
            } else if ("link".equals(proof.action())) {
                access.requireRecent(member); // The proof may have expired during provider consent.
                if (existing.isPresent() || users.methods(user.id()).contains(proof.provider())) throw conflict();
                users.attach(user.id(), proof.provider(), proof.subject()); // Unique key blocks concurrent owners.
            } else throw PasswordPolicy.invalid(); // Unsupported intent cannot become a login.
        });
    }

    void unlink(Member member, String provider) {
        transactions.executeWithoutResult(tx -> {
            var user = checked(member);
            access.requireRecent(member);
            var linked = users.methods(user.id()); // Read under the lock shared with provider attachment.
            if (provider == null || !linked.contains(provider) || (user.passwordHash() == null && linked.size() == 1)) {
                throw conflict(); // Preserve the last usable sign-in method.
            }
            users.detach(user.id(), provider);
            access.revokeOthers(member); // Previously signed-in devices must prove a remaining method.
        });
    }

    void requestEmail(Member member, String email, String peer) {
        passwords.admit(peer); // Bound repeated requests before the mail service reserves capacity.
        mail.requestChange(member, email, peer); // Runs its own transaction and sends after commit.
    }

    void confirmEmail(Member member, String secret) {
        transactions.executeWithoutResult(tx -> {
            checked(member); // Only the same live grant can consume the proof.
            String target = tokens.consumeChange(member, secret);
            users.changeEmail(member.owner(), target); // A uniqueness collision rolls back the proof deletion.
            users.invalidateLinks(member.owner()); // Invalidate any reset sent to the previous address.
            access.revokeOthers(member); // Keep this browser signed in under the updated address.
        });
    }

    void revoke(Member member, UUID id) {
        transactions.executeWithoutResult(tx -> {
            checked(member);
            access.requireRecent(member);
            if (id == null || id.equals(member.grant()) || !access.remove(member.owner(), id)) {
                throw conflict(); // The current device uses normal logout. Other accounts stay private.
            }
        });
    }
}
