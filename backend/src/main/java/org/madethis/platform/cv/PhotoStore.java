/*
 * Only generated UUIDs select files. Paths from requests are never accepted.
 * PostgreSQL associates every ID with an authenticated account and content digest.
 * A transaction lock protects the shared space budget across concurrent writers.
 * Reserve an immutable file with CREATE_NEW. A retry cannot replace existing bytes.
 * Rollback removes an uncommitted file. A database trigger queues committed removals.
 * The storage directory is separate from Nginx's web root and mounted privately.
 * Reads check ownership before opening a file and verify its size and digest.
 */
package org.madethis.platform.cv;

import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
class PhotoStore {
    private final JdbcTemplate db;
    private final Path directory;

    PhotoStore(JdbcTemplate db, Environment settings) throws IOException {
        this.db=db;
        String folder=settings.getProperty("CV_MEDIA_DIR");
        if (folder==null && "production".equals(settings.getProperty("APP_ENV")))
            throw new IllegalStateException("Configure private photo storage");
        var path=Path.of(folder==null?".local/cv-photos":folder).toAbsolutePath();
        Files.createDirectories(path);
        if (Files.isSymbolicLink(path) || !Files.isWritable(path)) throw new IOException("Private photo storage unavailable");
        directory=path.toRealPath();
    }

    private Path file(UUID id) { return directory.resolve(id+".jpg"); }

    private String digest(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (NoSuchAlgorithmException missing) { throw new IllegalStateException("Missing checksum provider"); }
    }

    boolean owns(UUID owner,UUID id) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM platform.media WHERE user_id=? AND id=?)",
                Boolean.class,owner,id));
    }

    UUID create(UUID owner,PhotoImage image) {
        // The account lock comes first. This independent transaction lock protects the installation-wide sum.
        db.queryForList("SELECT pg_advisory_xact_lock(24001)");
        Boolean space=db.queryForObject("""
                SELECT count(*) FILTER(WHERE user_id=?) < 10
                  AND coalesce(sum(bytes) FILTER(WHERE user_id=?),0)+? <= 10485760
                  AND coalesce(sum(bytes),0)+? <= 8589934592
                  AND (SELECT used_bytes<max_bytes FROM platform.capacity)
                  AND (SELECT count(*) FROM platform.media_removals)<100
                FROM platform.media
                """,Boolean.class,owner,owner,image.bytes().length,image.bytes().length);
        if (!Boolean.TRUE.equals(space)) throw new CvService.Problem("PHOTO_LIMIT",null);
        UUID id=UUID.randomUUID();
        try {
            if (Files.getFileStore(directory).getUsableSpace()<64L*1024*1024) throw new IOException();
            Files.createFile(file(id)); // Only clean up a path this operation successfully reserved.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) removeFile(id);
                }
            });
            Files.write(file(id),image.bytes(),StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        } catch (IOException unavailable) { throw new CvService.Problem("PHOTO_STORAGE",null); }
        db.update("INSERT INTO platform.media(id,user_id,bytes,width,height,digest) VALUES (?,?,?,?,?,?)",
                id,owner,image.bytes().length,image.width(),image.height(),digest(image.bytes()));
        return id;
    }

    byte[] read(UUID owner, UUID id) {
        var hashes=db.queryForList("SELECT digest FROM platform.media WHERE id=? AND user_id=?",String.class,id,owner);
        if(hashes.isEmpty()) throw new CvService.Problem("PHOTO_NOT_FOUND",null);
        try (var input=Files.newInputStream(file(id),LinkOption.NOFOLLOW_LINKS)) {
            byte[] data=input.readNBytes(1048577); // A corrupt volume must not cause an unbounded read.
            if(data.length>1048576 || !hashes.getFirst().equals(digest(data))) throw new IOException();
            return data;
        } catch(IOException unavailable) { throw new CvService.Problem("PHOTO_STORAGE",null); }
    }

    List<UUID> ids(UUID owner) {
        return db.queryForList("SELECT id FROM platform.media WHERE user_id=? ORDER BY id LIMIT 10",UUID.class,owner);
    }

    boolean published(UUID id) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM platform.publications WHERE photo_id=?)",
                Boolean.class,id));
    }

    void discard(UUID owner, UUID id) {
        // Both editable and published references pin a file until it is safe to remove.
        int removed=db.update("""
                DELETE FROM platform.media m WHERE m.user_id=? AND m.id=?
                  AND NOT EXISTS (SELECT 1 FROM platform.cvs c WHERE c.user_id=m.user_id
                    AND c.draft#>>'{personal,photoId}'=m.id::text)
                  AND NOT EXISTS (SELECT 1 FROM platform.publications p WHERE p.photo_id=m.id)
                """,owner,id);
        if(removed==0) throw new CvService.Problem("PHOTO_UNAVAILABLE",null);
    }

    void clean() {
        // Lock owners first. A second statement sees any draft committed before the lock was obtained.
        var expired=db.queryForList("""
                SELECT m.id FROM platform.media m JOIN platform.users u ON u.id=m.user_id
                WHERE m.created_at < now()-interval '24 hours' AND NOT EXISTS(
                  SELECT 1 FROM platform.cvs c WHERE c.user_id=m.user_id AND c.draft#>>'{personal,photoId}'=m.id::text)
                  AND NOT EXISTS (SELECT 1 FROM platform.publications p WHERE p.photo_id=m.id)
                ORDER BY m.created_at LIMIT 50 FOR UPDATE OF u SKIP LOCKED
                """,UUID.class);
        for (UUID id:expired) db.update("""
                DELETE FROM platform.media m WHERE m.id=? AND NOT EXISTS (
                  SELECT 1 FROM platform.cvs c WHERE c.user_id=m.user_id AND c.draft#>>'{personal,photoId}'=m.id::text)
                  AND NOT EXISTS (SELECT 1 FROM platform.publications p WHERE p.photo_id=m.id)
                """,id);
        for (UUID id:db.queryForList("SELECT id FROM platform.media_removals LIMIT 100 FOR UPDATE SKIP LOCKED",UUID.class)) {
            if(removeFile(id))db.update("DELETE FROM platform.media_removals WHERE id=?",id);
        }
    }

    private boolean removeFile(UUID id) {
        try { Files.deleteIfExists(file(id)); return true; }
        catch(IOException unavailable) {
            org.slf4j.LoggerFactory.getLogger(PhotoStore.class).warn("CV_PHOTO_CLEANUP_FAILED");
            return false; // A committed queue entry stays available for the next cleanup pass.
        }
    }
}
