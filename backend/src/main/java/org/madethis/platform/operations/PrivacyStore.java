/*
 * Read the private export through an explicit list of safe account fields.
 * Each query starts with the authenticated owner's UUID.
 * A single query snapshot includes website, routing and retained mailbox data.
 * Provider credentials, sign-in secrets and unrelated users are never selected.
 * Deletion preserves the minimum references needed by withdrawal workers.
 * The final account row disappears when ownership has been detached.
 * A short deletion ledger survives longer than the permitted backups.
 */
package org.madethis.platform.operations;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PrivacyStore {
    private final JdbcTemplate db;
    PrivacyStore(JdbcTemplate db) { this.db=db; }

    String export(UUID owner,String photos) {
        // Nested SELECTs restrict every collection independently. PostgreSQL escapes JSON text for us.
        // The mailbox service enforces 100 messages and five MiB before accepting mail.
        return db.queryForObject("""
                SELECT jsonb_build_object(
                  'photos',?::jsonb,'cv',(SELECT jsonb_build_object('revision',c.draft_revision,'document',c.draft)
                      FROM platform.cvs c WHERE c.user_id=u.id),
                  'publication',(SELECT jsonb_build_object('document',p.snapshot,'photoId',p.photo_id,
                      'revision',p.revision,'publishedAt',p.published_at) FROM platform.publications p WHERE p.user_id=u.id),
                  'email',u.email,'createdAt',u.created_at,'hasPassword',u.password_hash IS NOT NULL,
                  'signInMethods',ARRAY(SELECT provider FROM platform.auth_identities
                                       WHERE user_id=u.id ORDER BY provider LIMIT 10),
                  'website',(SELECT jsonb_build_object('handle',h.handle,'status',h.status,
                      'desiredMode',h.desired_mode,'appliedMode',h.applied_mode,'target',j.target)
                      FROM platform.handles h LEFT JOIN platform.dns_jobs j ON j.handle_id=h.id WHERE h.user_id=u.id),
                  'mailbox',(SELECT jsonb_build_object('destination',a.destination,'state',a.state,
                      'messages',ARRAY(SELECT to_jsonb(m) FROM (
                         SELECT folder,peer,reply_to,reference_id,subject,body,omitted,created_at,read_at,delivery
                         FROM platform.mail_messages WHERE alias_id=a.handle_id AND created_at>now()-interval '90 days'
                         ORDER BY created_at,id LIMIT 100) m))
                      FROM platform.email_aliases a WHERE a.owner_id=u.id)
                )::text FROM platform.users u WHERE u.id=? AND u.status='ACTIVE'
                """,String.class,photos,owner);
    }

    boolean hasWebsite(UUID owner) {
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM platform.handles WHERE user_id=?)",Boolean.class,owner));
    }

    void erase(UUID owner) {
        db.update("INSERT INTO platform.deletions(owner_id) VALUES (?)",owner); // Same commit as revocation.
        // update: Erase CV access even when DNS or mail withdrawal keeps an account shell.
        db.update("DELETE FROM platform.cvs WHERE user_id=?",owner);
        db.update("DELETE FROM platform.publications WHERE user_id=?",owner); // Release the public reference first.
        db.update("DELETE FROM platform.media WHERE user_id=?",owner); // A trigger queues private file deletion.
        db.update("DELETE FROM platform.access_grants WHERE user_id=?",owner); // Includes OAuth and pending changes.
        db.update("DELETE FROM platform.auth_tokens WHERE user_id=?",owner); // Invalidate old recovery links.
        db.update("DELETE FROM platform.auth_identities WHERE user_id=?",owner); // Detach linked sign-in subjects.
        db.update("""
                DELETE FROM platform.mail_messages WHERE alias_id IN
                    (SELECT handle_id FROM platform.email_aliases WHERE owner_id=?)
                """,owner); // Preserve quota charges without retaining message text.
        db.update("""
                UPDATE platform.users SET status='SUSPENDED',email=gen_random_uuid()::text||'@deleted.invalid',
                    password_hash=NULL,version=version+1,updated_at=statement_timestamp() WHERE id=?
                """,owner); // Keep only an unusable shell during provider cleanup.
        db.update("DELETE FROM platform.users WHERE id=? AND NOT EXISTS(SELECT 1 FROM platform.handles WHERE user_id=?)",
                owner,owner); // Immediate removal for a detached account.
    }

    void finish() {
        // SKIP LOCKED lets another worker finish an in-flight withdrawal without blocking this sweep.
        db.update("""
                DELETE FROM platform.users WHERE id IN (SELECT u.id FROM platform.users u
                    JOIN platform.deletions d ON u.id=d.owner_id WHERE u.status='SUSPENDED'
                    AND NOT EXISTS(SELECT 1 FROM platform.handles WHERE user_id=u.id)
                    LIMIT 50 FOR UPDATE OF u SKIP LOCKED)
                """);
        db.update("""
                DELETE FROM platform.deletions d WHERE requested_at<now()-interval '90 days'
                    AND NOT EXISTS(SELECT 1 FROM platform.users WHERE id=d.owner_id)
                """); // Never lose track of an incomplete removal.
    }
}
