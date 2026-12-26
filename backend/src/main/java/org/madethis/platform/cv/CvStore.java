/*
 * Bind all private queries to the owner supplied by the authenticated service.
 * A first save has no draft row to lock, but the account row always exists.
 * Locking that row serializes competing tabs and account deletion.
 * A unique owner constraint and an expected revision also guard the write itself.
 * PostgreSQL tracks only the last minute of saves, bounded to thirty timestamps.
 * All steps run on the transaction opened in CvService.
 */
package org.madethis.platform.cv;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate; // Each ? is bound separately from SQL text.
import org.springframework.stereotype.Repository;

@Repository
class CvStore {
    private final JdbcTemplate db;
    CvStore(JdbcTemplate db) { this.db = db; }

    boolean lock(UUID owner) {
        // A suspended or deleted account cannot start a new write after cleanup.
        return !db.queryForList("SELECT id FROM platform.users WHERE id=? AND status='ACTIVE' FOR UPDATE",
                UUID.class,owner).isEmpty();
    }

    CvService.Draft read(UUID owner) {
        // The unique index limits this lookup to a single private row.
        return db.query("SELECT draft_revision,draft::text FROM platform.cvs WHERE user_id=?",
                (row,n) -> new CvService.Draft(row.getLong(1),CvCodec.decode(row.getString(2))),owner)
                .stream().findFirst().orElseGet(() -> new CvService.Draft(0,CvDocument.empty()));
    }

    boolean fits(String json) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT octet_length(?::jsonb::text)<=?",Boolean.class,json,CvCodec.LIMIT));
    }

    boolean save(UUID owner, long expected, String json) {
        if (expected == 0) {
            return db.update("""
                    INSERT INTO platform.cvs(user_id,schema_version,draft,draft_revision,saves)
                    VALUES (?,1,?::jsonb,1,ARRAY[statement_timestamp()]) ON CONFLICT(user_id) DO NOTHING
                    """,owner,json) == 1;
        }
        // unnest turns timestamps into rows. Retain a rolling minute, then append the current save.
        return db.update("""
                WITH recent AS (
                    SELECT ARRAY(SELECT t FROM unnest(saves) t
                        WHERE t>statement_timestamp()-interval '1 minute') AS times
                    FROM platform.cvs WHERE user_id=?
                )
                UPDATE platform.cvs SET draft=?::jsonb,draft_revision=draft_revision+1,
                    saved_at=statement_timestamp(),saves=array_append(recent.times,statement_timestamp())
                FROM recent WHERE user_id=? AND draft_revision=? AND cardinality(recent.times)<30
                """,owner,json,owner,expected) == 1;
    }
}
