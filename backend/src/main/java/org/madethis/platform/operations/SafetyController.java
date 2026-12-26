/*
 * Reports use the main application's origin and CSRF proof, even for guests.
 * Every valid report receives the same empty 202 acknowledgement.
 * The administrator routes require a live session, role and recent identity check.
 * The authenticated Member comes from Spring, never a submitted user ID.
 * Only the claim ID and reviewed revision can select the moderation target.
 * The service decides whether the requested change remains safe.
 * Suspension stays in DnsController to keep its original provider cleanup path.
 */
package org.madethis.platform.operations;

import java.util.List;
import java.util.UUID;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class SafetyController {
    private final Moderation moderation;

    private final Privacy privacy; // Private actions share the authenticated session boundary.

    SafetyController(Moderation moderation, Privacy privacy) {
        this.moderation = moderation;
        this.privacy = privacy;
    }

    /** Use an attachment to keep the private document out of Angular state and history. */
    @GetMapping(value="/me/export",produces="application/json")
    org.springframework.http.ResponseEntity<String> export(@AuthenticationPrincipal Member member) {
        return org.springframework.http.ResponseEntity.ok().header("Cache-Control","no-store")
                .header("Content-Disposition","attachment; filename=account.json").body(privacy.export(member));
    }

    /** Only accept the explicit confirmation literal. The browser session selects the account. */
    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void delete(@AuthenticationPrincipal Member member, @RequestBody tools.jackson.databind.JsonNode decision,
                jakarta.servlet.http.HttpServletRequest request) {
        privacy.delete(member,decision.isObject() && decision.size()==1 && decision.path("confirmed").isBoolean()
                && decision.path("confirmed").asBoolean());
        var session=request.getSession(false); // Invalidate this server-side session after the commit.
        if (session!=null) session.invalidate();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @PostMapping("/public/reports")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void report(@RequestBody Moderation.Report report) { moderation.report(report); }

    /** Return counts only, never database connection details or request data. */
    @GetMapping("/admin/operations")
    Moderation.Summary summary(@AuthenticationPrincipal Member actor) {
        return moderation.summary(actor);
    }

    @GetMapping("/admin/reports")
    List<ReviewStore.Item> list(@AuthenticationPrincipal Member actor, @RequestParam(required=false) UUID after) {
        return moderation.list(actor, after); // Null starts from the first row.
    }

    @PostMapping("/admin/handles/{id}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void restore(@AuthenticationPrincipal Member actor, @PathVariable UUID id, @RequestBody Moderation.Decision input) {
        moderation.decide(actor, id, input, true); // Restore only an already withdrawn handle.
    }

    @PostMapping("/admin/handles/{id}/dismiss")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void dismiss(@AuthenticationPrincipal Member actor, @PathVariable UUID id, @RequestBody Moderation.Decision input) {
        moderation.decide(actor, id, input, false); // Dismiss the reviewed case without changing service.
    }
}
