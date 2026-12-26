/*
 * An editor or connected client can propose a change. Only the owner confirms it.
 * The authenticated account lock prevents a concurrent save during approval.
 * The website key protects against replay and the revision protects the content.
 * Apply the visibility projection again inside the same transaction as the write.
 * Never trust an earlier preview or accept caller-supplied public HTML or photos.
 * Withdrawal remains possible even if the current draft is incomplete.
 * All failures leave the previous public copy intact.
 */
package org.madethis.platform.cv;

import java.util.UUID;
import org.madethis.platform.auth.AccountSessions;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PublicationService {
    private final AccountSessions sessions;
    private final CvStore drafts;
    private final PublicationStore sites;

    private final PhotoStore photos;

    PublicationService(AccountSessions sessions,CvStore drafts,PublicationStore sites,PhotoStore photos) {
        this.photos=photos;
        this.sessions=sessions;
        this.drafts=drafts;
        this.sites=sites;
    }

    /** The internal renderer gets only approved content and an optional public asset path. */
    public record Page(CvDocument document,String photo) {}

    @Transactional(readOnly=true)
    public Page page(String handle) {
        var current=sites.hosted(handle);
        if(current==null) return null; // Unknown, suspended or external.
        if(current.snapshot()==null) return new Page(null,null); // The name exists but has no approved CV.
        var url=current.photo()==null ? null : "/api/v1/public/assets/"+current.publication();
        return new Page(CvCodec.decode(current.snapshot()),url);
    }

    /** Check the host and current publication on every image request. Old links immediately expire. */
    @Transactional(readOnly=true)
    public byte[] portrait(String handle,UUID id) {
        var current=sites.hosted(handle);
        if(current==null || current.photo()==null || !id.equals(current.publication())) return null;
        return photos.read(current.owner(),current.photo());
    }

    public record Target(UUID key,String handle,boolean published) {}
    public record Preview(long revision,CvDocument document,UUID photo,boolean ready,Target target) {}
    public record Decision(UUID key,Long expectedRevision,boolean confirmed) {}

    /** Use one locked account and website state for all values shown in the confirmation panel. */
    @Transactional
    public Preview review(Member member) {
        sessions.lockAndCheck(member); // Checks a live session. A recent password is optional for this operation.
        var draft=drafts.read(member.owner());
        var selected=PublicCv.select(draft.document());
        return new Preview(draft.revision(),selected.document(),selected.photo(),selected.ready(),sites.target(member.owner()));
    }

    /** Only the browser can confirm a change. A replay cannot resurrect a withdrawn site. */
    @Transactional
    public Target decide(Member member, Decision choice, boolean publish) {
        sessions.lockAndCheck(member);
        var owner=member.owner();
        if(!choice.confirmed()) throw new CvService.Problem("CONFIRMATION_REQUIRED",null);
        var target=sites.target(owner);
        if(target==null || !target.key().equals(choice.key())) throw new CvService.Problem("SITE_CHANGED",null);
        if(publish) {
            var draft=drafts.read(owner);
            if(choice.expectedRevision()==null || choice.expectedRevision()!=draft.revision())
                throw new CvService.Problem("VERSION_CONFLICT",draft.revision());
            var cv=PublicCv.select(draft.document());
            if(!cv.ready()) throw new CvService.Problem("INCOMPLETE_CV",null);
            sites.replace(owner,draft.revision(),cv);
        } else {
            sites.withdraw(owner); // Independent of the current draft's shape or revision.
        }
        sites.rotate(owner);
        return sites.target(owner);
    }
}
