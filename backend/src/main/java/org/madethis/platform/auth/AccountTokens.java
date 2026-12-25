package org.madethis.platform.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Internal proof of access to an account email. The caller must already be in a
 * transaction so an unsuccessful account change also rolls back token consumption.
 * No browser or MCP endpoint can call these methods directly.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class AccountTokens {
    /** A reset link must never double as an email confirmation, even for the same account. */
    enum Purpose {
        VERIFY_EMAIL(Duration.ofHours(24)),
        RESET_PASSWORD(Duration.ofMinutes(30));

        private final Duration lifetime;

        Purpose(Duration lifetime) {
            this.lifetime = lifetime;
        }
    }

    private final SecureRandom random = new SecureRandom();
    private final AuthTokenRepository repository;

    AccountTokens(AuthTokenRepository repository) {
        this.repository = repository;
    }

    /**
     * Return the random URL-safe secret once for the notification sender.
     * Only its digest reaches the database. Never log the secret or persist the link.
     */
    public String issue(UUID owner, Purpose purpose) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        repository.insert(owner, purpose, digest(secret), purpose.lifetime);
        return secret;
    }

    /**
     * Return the stored owner only on first use of a live link for this purpose.
     * The calling service must still check the account state before committing.
     */
    public Optional<UUID> consume(String secret, Purpose purpose) {
        // Exactly 32 random bytes yield 43 unpadded Base64 characters. Bound work on untrusted input.
        if (secret == null || secret.length() != 43) {
            return Optional.empty();
        }
        return repository.consume(digest(secret), purpose);
    }

    /** Fast hashing is for high-entropy random secrets only. Passwords require a password encoder. */
    private static byte[] digest(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Required JDK message digest unavailable", unavailable);
        }
    }
}
