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
    private final PhotoStore photos;
    CvService(CvStore store,PhotoStore photos) { this.store = store; this.photos=photos; }

    /** Stage a decoded file. Only a later successful save can attach it to a revision. */
    @Transactional
    public UUID upload(UUID owner, byte[] bytes, String type) {
        PhotoImage image=PhotoImage.process(bytes,type);
        if(!store.lock(owner)) throw new Problem("ACCESS_DENIED",null);
        return photos.create(owner,image);
    }

    /** Read just one authenticated owner's JPEG, with no public file URL. */
    @Transactional(readOnly=true)
    public byte[] photo(UUID owner,UUID id) { return photos.read(owner,id); }

    /** Delete an unused staged image. A referenced file stays available to the draft. */
    @Transactional
    public void discard(UUID owner, UUID id) {
        if(!store.lock(owner)) throw new Problem("ACCESS_DENIED",null);
        photos.discard(owner,id);
    }

    /** Export staged and attached images to the recently verified owner only. Jackson encodes bytes as Base64. */
    @Transactional(readOnly=true)
    public java.util.Map<UUID,byte[]> exportPhotos(UUID owner) {
        var files=new java.util.LinkedHashMap<UUID,byte[]>();
        for (UUID id:photos.ids(owner)) files.put(id,photos.read(owner,id));
        return files;
    }

    /** A failed deletion is durable. A later scheduled pass retries only the queued UUID. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000)
    @Transactional
    public void removeUnused() { photos.clean(); }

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
        Draft previous = store.read(owner);
        long current = previous.revision();
        if (current != change.expectedRevision()) throw new Problem("VERSION_CONFLICT",current);
        // Asset identifiers are private. Reject unowned references before storing any change.
        UUID next = change.document().personal().photoId();
        UUID old = previous.document().personal().photoId();
        if (next != null && !photos.owns(owner,next)) throw new Problem("INVALID_CV",null);
        if (!store.save(owner,current,json)) throw new Problem("SAVE_LIMIT",null);
        // This happens after the revision check so a stale tab can never delete the winner's photo.
        if(old != null && !old.equals(next) && !photos.published(old)) photos.discard(owner,old);
        return new Draft(current + 1,change.document());
    }
}
