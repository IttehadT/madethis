/*
 * The browser and authorized MCP clients share one read and save path.
 * Authentication supplies an owner UUID independently of the submitted JSON.
 * Editing needs no handle and saving cannot publish a document.
 * Compare the expected revision under a database lock to prevent lost updates.
 * A stale writer gets only the latest revision number and keeps its local work.
 * Transactional methods return to the caller only after Spring commits the write.
 * Validation and quota failures use stable codes without private field values.
 */
package org.madethis.platform.cv;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CvService {
    private final CvStore store;
    CvService(CvStore store) { this.store = store; }

    /** The initial response has revision zero. The first successful save returns one. */
    public record Draft(long revision, CvDocument document) {}

    /** A failure contains a revision only when the caller must compare two saved versions. */
    public static final class Problem extends RuntimeException {
        private final Long revision;
        Problem(String code, Long revision) { super(code); this.revision = revision; }
        public Long revision() { return revision; }
    }

    /** Read the caller's own draft without allocating a database row or requiring a website. */
    @Transactional(readOnly=true)
    public Draft read(UUID owner) { return store.read(owner); }

    /** Replace one complete document if no other writer advanced its revision. */
    @Transactional
    public Draft save(UUID owner, byte[] request) {
        CvCodec.Change change;
        try { change = CvCodec.parse(request); }
        catch (IllegalArgumentException invalid) { throw new Problem("INVALID_CV",null); }
        String json = CvCodec.encode(change.document());
        if (!store.fits(json)) throw new Problem("CV_TOO_LARGE",null);
        if (!store.lock(owner)) throw new Problem("ACCESS_DENIED",null);
        long current = store.read(owner).revision();
        if (current != change.expectedRevision()) throw new Problem("VERSION_CONFLICT",current);
        // Asset identifiers are private. Reject unowned references before storing any change.
        if (change.document().personal().photoId() != null) throw new Problem("INVALID_CV",null);
        if (!store.save(owner,current,json)) throw new Problem("SAVE_LIMIT",null);
        return new Draft(current + 1,change.document());
    }
}
