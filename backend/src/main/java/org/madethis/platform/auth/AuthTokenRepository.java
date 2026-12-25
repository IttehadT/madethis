package org.madethis.platform.auth;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** PostgreSQL owns the clock and serializes competing requests for one digest. */
@Repository
class AuthTokenRepository {
    private final JdbcClient jdbc;

    AuthTokenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Use the same statement timestamp as the created_at default, even in a long transaction. */
    void insert(UUID owner, AccountTokens.Purpose purpose, byte[] digest, Duration lifetime) {
        jdbc.sql("""
                INSERT INTO platform.auth_tokens (user_id, purpose, token_hash, expires_at)
                VALUES (:owner, :purpose, :hash, statement_timestamp() + :seconds * interval '1 second')
                """)
                .param("owner", owner)
                .param("purpose", purpose.name())
                .param("hash", digest)
                .param("seconds", lifetime.toSeconds())
                .update();
    }

    /**
     * A separate read followed by an unconditional write could accept two requests.
     * After a competing commit PostgreSQL checks consumed_at again. Only the winner
     * receives a user ID. Expiry is measured when this redemption statement begins.
     */
    Optional<UUID> consume(byte[] digest, AccountTokens.Purpose purpose) {
        return jdbc.sql("""
                UPDATE platform.auth_tokens
                   SET consumed_at = statement_timestamp()
                 WHERE token_hash = :hash AND purpose = :purpose
                   AND consumed_at IS NULL AND expires_at > statement_timestamp()
                RETURNING user_id
                """)
                .param("hash", digest)
                .param("purpose", purpose.name())
                .query(UUID.class)
                .optional();
    }
}
