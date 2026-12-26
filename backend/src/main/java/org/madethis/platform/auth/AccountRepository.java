/*
 * Account workflows use this repository for identity reads and writes.
 * Only a pending account may become verified through an email confirmation.
 * PostgreSQL compares lower-case addresses while retaining the original spelling.
 * A verified owner always wins over an unconfirmed signup for the same mailbox.
 * The partial unique index from migration V2 arbitrates competing writes.
 * SQL parameters keep supplied addresses separate from SQL instructions.
 * Services own transactions so related token and account changes commit together.
 */
package org.madethis.platform.auth; // This type never leaves the account feature.

import java.util.Locale; // Case conversion is independent of the server language.
import java.util.Optional; // A missing record is an expected result.
import java.util.UUID; // An opaque database identifier.

import org.springframework.jdbc.core.simple.JdbcClient; // Named parameters and typed result mapping.
import org.springframework.stereotype.Repository; // Register a Spring persistence component.

@Repository
class AccountRepository {
    private final JdbcClient db; // Reuses the connection inside the service transaction.

    AccountRepository(JdbcClient db) {
        this.db = db; // Spring supplies a client for the configured data source.
    }

    /** Registration can close under storage pressure while existing users still sign in. */
    boolean admitting() {
        return db.sql("SELECT NOT hold_signup AND used_bytes<max_bytes FROM platform.capacity")
                .query(Boolean.class).single();
    }

    Optional<UUID> pending(String email, boolean create) {
        String key = email.toLowerCase(Locale.ROOT); // Match the generated ASCII comparison column.
        // Serialize signup requests for this address even before a user row exists.
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", key).query((row, index) -> true).single(); // Released at transaction end.
        if (verified(key).isPresent()) return Optional.empty(); // Never overwrite an existing owner.
        var existing = db.sql("""
                SELECT id FROM platform.users WHERE email_normalized = :key AND status = 'PENDING'
                AND password_hash IS NULL ORDER BY created_at DESC LIMIT 1 FOR UPDATE
                """).param("key", key).query(UUID.class).optional(); // Reuse the same passwordless pending row.
        if (!create || existing.isPresent()) return existing; // A resend cannot create an account.
        return db.sql("INSERT INTO platform.users(email) VALUES (:email) RETURNING id")
                .param("email", email).query(UUID.class).optional(); // No credential exists until confirmation.
    }

    Optional<UUID> verified(String email) {
        return db.sql("SELECT id FROM platform.users WHERE email_normalized = :key AND email_verified_at IS NOT NULL")
                .param("key", email.toLowerCase(Locale.ROOT)).query(UUID.class).optional(); // Includes suspended owners.
    }

    void activate(UUID id, String encoded) {
        int changed = db.sql("""
                UPDATE platform.users SET password_hash = :encoded, status = 'ACTIVE',
                    email_verified_at = statement_timestamp(), updated_at = statement_timestamp(), version = version + 1
                WHERE id = :id AND status = 'PENDING' AND password_hash IS NULL
                """).param("encoded", encoded).param("id", id).update(); // Atomic transition to a verified account.
        if (changed != 1) throw PasswordPolicy.invalid(); // Roll back token use when the state has changed.
    }

    record Login(UUID id, String email, String passwordHash, long version) {
        @Override public String toString() { return "[private account]"; } // Never log the encoding.
    }

    Optional<Login> login(String email) {
        return db.sql("""
                SELECT id,email,password_hash,version FROM platform.users
                WHERE status='ACTIVE' AND email_normalized=:key
                """).param("key", email.toLowerCase(Locale.ROOT)).query(Login.class).optional();
    }

    Login lock(UUID id) {
        return db.sql("""
                SELECT id,email,password_hash,version FROM platform.users
                WHERE id=:id AND status='ACTIVE' FOR UPDATE
                """).param("id", id).query(Login.class).optional().orElseThrow(AccountSessions::denied);
    }

    Optional<UUID> identity(String provider, String subject) {
        return db.sql("SELECT user_id FROM platform.auth_identities WHERE provider=:provider AND subject=:subject")
                .param("provider", provider).param("subject", subject).query(UUID.class).optional();
    }

    void attach(UUID owner, String provider, String subject) {
        db.sql("INSERT INTO platform.auth_identities(user_id,provider,subject) VALUES(:owner,:provider,:subject)")
                .param("owner", owner).param("provider", provider).param("subject", subject).update();
    }

    Login providerAccount(LocalAuthorization.Identity proof, boolean signup) {
        var known = identity(proof.provider(), proof.subject()); // The provider's immutable ID wins over email.
        if (known.isPresent()) {
            var account = lock(known.get()); // Wait for concurrent unlink operations.
            if (!known.equals(identity(proof.provider(), proof.subject()))) throw AccountSessions.denied();
            return account; // Recheck the same mapping under the owner lock.
        }
        if (!signup || !admitting()) throw AccountSessions.denied(); // Known linked accounts already returned.
        String email = PasswordPolicy.address(proof.email()); // A verified address may still fail local syntax.
        if (verified(email).isPresent()) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT); // Explicit linking requires an authenticated owner.
        UUID owner = db.sql("""
                INSERT INTO platform.users(email,status,email_verified_at)
                VALUES(:email,'ACTIVE',statement_timestamp()) RETURNING id
                """).param("email", email).query(UUID.class).single(); // The verified email index decides any race.
        attach(owner, proof.provider(), proof.subject()); // A subject collision rolls the user insert back too.
        return lock(owner);
    }

    java.util.List<String> methods(UUID owner) {
        return db.sql("""
                SELECT DISTINCT provider FROM platform.auth_identities
                WHERE user_id=:owner AND provider IN ('github','google') ORDER BY provider LIMIT 2
                """).param("owner", owner).query(String.class).list(); // Only supported providers can count.
    }

    void detach(UUID owner, String provider) {
        db.sql("DELETE FROM platform.auth_identities WHERE user_id=:owner AND provider=:provider")
                .param("owner", owner).param("provider", provider).update(); // The owner is already locked.
        db.sql("UPDATE platform.users SET version=version+1,updated_at=statement_timestamp() WHERE id=:owner")
                .param("owner", owner).update(); // Invalidate a concurrent provider credential check.
    }

    Login active(UUID owner) {
        return db.sql("SELECT id,email,password_hash,version FROM platform.users WHERE id=:id AND status='ACTIVE'")
                .param("id", owner).query(Login.class).optional().orElseThrow(AccountSessions::denied);
    }

    void changeEmail(UUID owner, String target) {
        db.sql("""
                UPDATE platform.users SET email=:target,email_verified_at=statement_timestamp(),
                    updated_at=statement_timestamp(),version=version+1 WHERE id=:owner AND status='ACTIVE'
                """).param("target", target).param("owner", owner).update(); // The partial unique index decides collisions.
    }

    void reset(UUID id, String encoded) {
        int changed = db.sql("""
                UPDATE platform.users SET password_hash=:hash,version=version+1,updated_at=statement_timestamp()
                WHERE id=:id AND status='ACTIVE' AND password_hash IS NOT NULL
                """).param("hash", encoded).param("id", id).update(); // Never add a password to a provider-only user.
        if (changed != 1) throw PasswordPolicy.invalid();
    }

    void discardUnused(UUID id) {
        db.sql("""
                DELETE FROM platform.users u WHERE id = :id AND status = 'PENDING' AND password_hash IS NULL
                AND NOT EXISTS (SELECT 1 FROM platform.auth_tokens WHERE user_id = u.id)
                """).param("id", id).update(); // Keep any pending user with a previously issued link.
    }

    void invalidateLinks(UUID id) {
        db.sql("DELETE FROM platform.auth_tokens WHERE user_id = :id AND consumed_at IS NULL")
                .param("id", id).update(); // Outstanding older links can no longer change this account.
    }
}
