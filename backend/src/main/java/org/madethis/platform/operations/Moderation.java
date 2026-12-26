/*
 * Receive anonymous reports without collecting a reporter identity.
 * Use the same label policy as claim and search, including lowercase normalization.
 * Only a recently reauthenticated administrator can read the queue or resolve cases.
 * The normal suspension service still owns the DNS and mail withdrawal transaction.
 * Restoration requires a reviewed claim revision and completed provider cleanup.
 * Every decision locks the actor before the target, like other account writes.
 * Expired reports can disappear without automatically lifting a suspension.
 */
package org.madethis.platform.operations;

import java.util.List;
import java.util.UUID;
import org.madethis.platform.auth.AccountSessions;
import org.madethis.platform.auth.AccountSessions.Member;
import org.madethis.platform.claim.HandlePolicy;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class Moderation {
    private final Operations operations;
    private final ReviewStore cases;
    private final AccountSessions sessions;

    Moderation(ReviewStore cases, AccountSessions sessions, Operations operations) {
        this.operations=operations;
        this.cases = cases;
        this.sessions = sessions;
    }

    enum Reason { SPAM, PHISHING, ABUSE } // A closed vocabulary prevents personal details in free text.
    record Report(String handle, Reason reason) {}
    record Decision(long revision, Boolean confirmed) {}

    @Transactional
    void report(Report report) {
        if (report.reason()==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String label = HandlePolicy.normalize(report.handle())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
        cases.report(label, report.reason().name()); // A valid spelling gets the same answer for every owner.
    }

    private void authorize(Member member) {
        boolean recent = sessions.lockAndCheck(member); // Read a fresh session while holding the account lock.
        if (!cases.admin(member.owner())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (!recent) throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED);
    }

    @Transactional
    List<ReviewStore.Item> list(Member member, UUID after) {
        authorize(member);
        return cases.page(after); // The next cursor is the last returned ID.
    }

    @Transactional
    void decide(Member member, UUID id, Decision input, boolean restore) {
        authorize(member);
        if (!Boolean.TRUE.equals(input.confirmed()) || input.revision()<1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (!cases.resolve(member.owner(), id, input.revision(), restore))
            throw new ResponseStatusException(HttpStatus.CONFLICT); // Changed revision or outstanding withdrawal.
    }

    record Summary(Operations.Metrics metrics, List<String> alerts) {}

    @Transactional
    Summary summary(Member actor) {
        authorize(actor); // The dashboard and queue use the same live role and reauthentication rule.
        var metrics=operations.snapshot();
        return new Summary(metrics,metrics.warnings());
    }

    @Scheduled(fixedDelay=3600000)
    void expire() { cases.expire(); } // Hourly maintenance is independent of admin activity.
}
