/*
 * This service prepares and redeems one-time email links.
 * A future signup or password reset service supplies the account ID and purpose.
 * The sender receives a random secret. PostgreSQL receives only its digest.
 * A digest is a fixed-size fingerprint we can compare when a link comes back.
 * The purpose and deadline prevent using one kind of link for another action.
 * A single database change decides which simultaneous click succeeds.
 * Both methods must run inside the account change so rollback undoes the click too.
 */
package org.madethis.platform.auth; // This package contains the account authentication code.

import java.nio.charset.StandardCharsets; // Defines UTF-8 for the conversion from characters to bytes.
import java.security.MessageDigest; // The JDK provides a message digest implementation.
import java.security.NoSuchAlgorithmException; // Java requires us to handle a missing digest implementation.
import java.security.SecureRandom; // Generates unpredictable bytes for a link.
import java.time.Duration; // Express lifetimes with explicit units.
import java.util.Base64; // Encodes bytes as characters suitable for URLs.
import java.util.Optional; // Represents either a present owner or no valid proof.
import java.util.UUID; // Identifies one stored account without using its email.

import org.springframework.stereotype.Service; // Spring detects classes marked @Service.
import org.springframework.transaction.annotation.Propagation; // Defines how a method joins a transaction.
// Spring applies the chosen transaction policy when callers use the bean.
import org.springframework.transaction.annotation.Transactional;

/**
 * Internal proof of access to an account email. The caller must already be in a
 * transaction so an unsuccessful account change also rolls back token consumption.
 * No browser or MCP endpoint can call these methods directly.
 */
@Service // A service holds application rules and receives its repository from Spring.
@Transactional(propagation = Propagation.MANDATORY) // MANDATORY rejects a call without an active transaction.
class AccountTokens { // Package access keeps token handling internal to auth.
    /** A reset link must never double as an email confirmation, even for the same account. */
    enum Purpose { // An enum limits callers to a fixed list of choices.
        VERIFY_EMAIL(Duration.ofHours(24)), // Pass 24 hours into the constructor below.
        RESET_PASSWORD(Duration.ofMinutes(30)); // The final constant ends with a semicolon because fields follow.

        private final Duration lifetime; // One lifetime per purpose, fixed after construction.

        Purpose(Duration lifetime) { // This constructor is invoked for each enum value.
            this.lifetime = lifetime; // this.lifetime is the field. The right-hand name is the argument.
        }

        /** The mail template quotes the same duration used for the stored expiry. */
        String lifetimeText() {
            return lifetime.toMinutes() % 60 == 0 // A zero remainder means whole hours.
                    ? lifetime.toHours() + " hours" : lifetime.toMinutes() + " minutes"; // Keep short links precise.
        }
    }

    private final SecureRandom random = new SecureRandom(); // One random generator is reused across calls.
    private final AuthTokenRepository repository; // The repository owns the SQL for persistence.

    AccountTokens(AuthTokenRepository repository) { // Spring provides the repository when creating this service.
        this.repository = repository; // Save the dependency for issuing and consuming links.
    }

    /**
     * Return the random URL-safe secret once for the notification sender.
     * Only its digest reaches the database. Never log the secret or persist the link.
     */
    public String issue(UUID owner, Purpose purpose) { // Returns text. The two parameters identify who and why.
        String secret = generate(); // Share the same strong random generator with email changes.
        repository.insert(owner, purpose, digest(secret), purpose.lifetime);
        return secret; // The sender receives the only raw copy returned by this method.
    }

    /** Bind a different address to both the account and the initiating browser. */
    public String issueChange(AccountSessions.Member member, String email) {
        String secret = generate();
        repository.change(member, email, digest(secret)); // A separate table isolates the purpose.
        return secret;
    }

    /** Return only the stored target. The browser never chooses it during redemption. */
    public String consumeChange(AccountSessions.Member member, String proof) {
        if (proof == null || proof.length() != 43) throw PasswordPolicy.invalid();
        return repository.redeemChange(member, digest(proof)).orElseThrow(PasswordPolicy::invalid);
    }

    private String generate() {
        byte[] bytes = new byte[32]; // Allocate space for 32 bytes. The array initially contains zeros.
        random.nextBytes(bytes); // Fill the same array with random data.
        // Encode bytes for a URL without trailing equals signs.
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return secret; // The caller hashes this value before any database write.
    }

    /**
     * Return the stored owner only on first use of a live link for this purpose.
     * The calling service must still check the account state before committing.
     */
    // Optional<UUID> lets the caller handle an invalid link without guessing an owner.
    public Optional<UUID> consume(String secret, Purpose purpose) {
        // Exactly 32 random bytes yield 43 unpadded Base64 characters. Bound work on untrusted input.
        if (secret == null || secret.length() != 43) { // || short-circuits. A missing value skips the length check.
            return Optional.empty(); // Exit before any database work.
        }
        return repository.consume(digest(secret), purpose); // Look up the digest and the requested action together.
    }

    /** Fast hashing is for high-entropy random secrets only. Passwords require a password encoder. */
    private static byte[] digest(String secret) { // static lets this helper run without service state. It returns a byte array.
        try { // try groups operations that may throw the checked exception handled below.
            // Convert the supplied characters to bytes and obtain a 32-byte digest.
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException unavailable) { // catch names the failure so it can be preserved as the cause.
            // A platform setup failure cannot be treated as an invalid user link.
            throw new IllegalStateException("Required JDK message digest unavailable", unavailable);
        }
    }
}
