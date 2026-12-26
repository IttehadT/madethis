/*
 * The same fresh browser proof protects exporting and deleting private data.
 * A single transaction holds the account lock until the operation finishes.
 * The caller never supplies a target account or any provider identifiers.
 * Erasure stops publication, revokes active credentials and removes private data.
 * Provider withdrawal runs later under the normal job and quota controls.
 * Only a detached account can be removed by the maintenance sweep.
 * A failed write rolls back all intended changes, including queued work.
 */
package org.madethis.platform.operations;

import org.madethis.platform.auth.AccountSessions;
import org.madethis.platform.auth.AccountSessions.Member;
import org.madethis.platform.dns.DnsService;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class Privacy {
    private final AccountSessions sessions;
    private final PrivacyStore store;
    private final DnsService dns;

    private final org.madethis.platform.cv.CvService cvs;
    private final tools.jackson.databind.ObjectMapper json;

    Privacy(AccountSessions sessions, PrivacyStore store, DnsService dns,
            org.madethis.platform.cv.CvService cvs, tools.jackson.databind.ObjectMapper json) {
        this.cvs=cvs;
        this.json=json;
        this.sessions=sessions;
        this.store=store;
        this.dns=dns;
    }

    private void verify(Member member) {
        if (!sessions.lockAndCheck(member)) throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED);
    }

    /** Return a single JSON document for the authenticated, recently verified account. */
    @Transactional
    String export(Member member) {
        verify(member);
        // update: The same owner lock protects the draft and its bounded private uploads.
        return store.export(member.owner(),json.writeValueAsString(cvs.exportPhotos(member.owner())));
    }

    /** A deliberate decision must still be backed by a current browser grant. */
    @Transactional
    void delete(Member member, boolean confirmed) {
        verify(member);
        if (!confirmed) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (store.hasWebsite(member.owner())) dns.eraseWebsite(member.owner()); // Includes mail cancellation.
        store.erase(member.owner()); // Erase content immediately, even during an outage.
    }

    @Transactional
    @Scheduled(fixedDelay=60000)
    void finish() { store.finish(); } // Revisit accounts left behind by asynchronous work.
}
