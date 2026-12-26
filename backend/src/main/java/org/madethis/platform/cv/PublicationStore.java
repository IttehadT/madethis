/*
 * PostgreSQL owns the single current publication for each active hosted name.
 * The service locks the owner before locking this website, just like DNS changes.
 * The browser receives a rotating proof of the exact website state it reviewed.
 * Another publish, unpublish, suspension or external switch invalidates the proof.
 * SQL copies no user login, mailbox or draft into the public read path.
 * The unique website key prevents two competing public copies from existing.
 * Photo ownership is also checked by the composite foreign key in V25.
 */
package org.madethis.platform.cv;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PublicationStore {
    private final JdbcTemplate db;

    PublicationStore(JdbcTemplate db) { this.db=db; }

    // This internal row can include keys for storage, but is never serialized as the HTTP response.
    record Hosted(UUID owner,UUID publication,UUID photo,String snapshot) {}

    Hosted hosted(String handle) {
        // An active hosted name without a publication has a null snapshot. All other states are unavailable.
        return db.query("""
                SELECT h.user_id,p.id,p.photo_id,p.snapshot::text
                FROM platform.handles h JOIN platform.users u ON u.id=h.user_id
                LEFT JOIN platform.publications p ON p.handle_id=h.id AND p.user_id=h.user_id
                WHERE h.handle=? AND h.status='ACTIVE' AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
                  AND h.desired_mode='HOSTED' AND h.applied_mode='HOSTED'
                  AND NOT EXISTS(SELECT 1 FROM platform.dns_jobs j WHERE j.handle_id=h.id)
                """,(row,n)->new Hosted(row.getObject(1,UUID.class),row.getObject(2,UUID.class),
                        row.getObject(3,UUID.class),row.getString(4)),handle).stream().findFirst().orElse(null);
    }

    // Lock the website while deciding whether this exact consent still applies.
    PublicationService.Target target(UUID owner) {
        return db.query("""
                SELECT h.publication_key,h.handle, EXISTS(SELECT 1 FROM platform.publications p WHERE p.handle_id=h.id)
                FROM platform.handles h JOIN platform.users u ON h.user_id=u.id
                WHERE h.user_id=? AND h.status='ACTIVE' AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
                  AND h.desired_mode='HOSTED' AND h.applied_mode='HOSTED'
                  AND NOT EXISTS(SELECT 1 FROM platform.dns_jobs j WHERE j.handle_id=h.id)
                FOR UPDATE OF h
                """,(row,n)->new PublicationService.Target(row.getObject(1,UUID.class),
                        row.getString(2),row.getBoolean(3)),owner).stream().findFirst().orElse(null);
    }

    // A new public ID makes yesterday's image URL expire even on replacement.
    void replace(UUID owner,long revision, PublicCv cv) {
        int count=db.update("""
                INSERT INTO platform.publications(handle_id,user_id,revision,snapshot,photo_id)
                SELECT id,user_id,?,?::jsonb,? FROM platform.handles WHERE user_id=?
                ON CONFLICT(handle_id) DO UPDATE SET id=gen_random_uuid(),revision=excluded.revision,
                    snapshot=excluded.snapshot,photo_id=excluded.photo_id,published_at=statement_timestamp()
                """,revision,CvCodec.encode(cv.document()),cv.photo(),owner);
        if(count!=1) throw new CvService.Problem("SITE_CHANGED",null);
    }

    void withdraw(UUID owner) {
        if(db.update("DELETE FROM platform.publications WHERE user_id=?",owner)!=1)
            throw new CvService.Problem("SITE_CHANGED",null);
    }

    void rotate(UUID owner) {
        db.update("UPDATE platform.handles SET publication_key=gen_random_uuid() WHERE user_id=?",owner);
    }
}
