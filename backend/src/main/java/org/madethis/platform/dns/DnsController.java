/*
 * This private controller adapts HTTP and browser session data for DnsService.
 * Spring Security validates the main host, exact origin, CSRF and live grant.
 * Keep one short-lived preview per browser so two tabs cannot mix their inputs.
 * Return only the display data. Never serialize the stored member or grant.
 * Successful confirmation clears the preview and returns an operation revision.
 * Map predictable failures to safe status codes, even on malformed JSON.
 */
package org.madethis.platform.dns;

import java.util.UUID; // Correlate a problem without including its input.
import jakarta.servlet.http.HttpSession; // Trusted, server-side browser state.
import org.madethis.platform.auth.AccountSessions.Member; // Session principal.
import org.springframework.http.*; // HTTP status and structured problem responses.
import org.springframework.http.converter.HttpMessageNotReadableException; // Invalid JSON.
import org.springframework.security.core.annotation.AuthenticationPrincipal; // Inject signed-in member.
import org.springframework.web.bind.annotation.*; // Declare JSON routes.

@RestController
@RequestMapping("/api/v1")
class DnsController {
    private static final String KEY = DnsController.class.getName(); // Avoid sharing keys with login.
    private final DnsService service;
    private final DnsRequests requests; // MCP proposals need a separate, browser-only decision.
    DnsController(DnsService service, DnsRequests requests) {
        this.service = service;
        this.requests = requests;
    }

    /** No account ID is accepted from the browser. The authenticated session chooses the list. */
    @GetMapping("/me/connections/actions")
    java.util.List<DnsRequests.Proposal> proposals(@AuthenticationPrincipal Member member) {
        return requests.review(member);
    }

    /** Reject extra fields and string coercion. Only literal true or false can resolve this ID. */
    @PostMapping("/me/connections/actions/{id}")
    ResponseEntity<DnsService.Receipt> decide(@AuthenticationPrincipal Member member, @PathVariable UUID id,
                                              @RequestBody tools.jackson.databind.JsonNode decision) {
        if (!decision.isObject() || decision.size()!=1 || !decision.path("confirmed").isBoolean())
            throw new DnsService.Refusal("CONFIRMATION_REQUIRED");
        var queued = requests.decide(member, id, decision.get("confirmed").asBoolean());
        return queued == null ? ResponseEntity.noContent().build() : ResponseEntity.accepted().body(queued);
    }

    record Release(String handle, boolean confirmed) {} // update: Must match the exact owned spelling.

    @PostMapping("/me/handle/release")
    ResponseEntity<DnsService.Receipt> release(@AuthenticationPrincipal Member member, @RequestBody Release input) {
        var queued = service.release(member,input.handle(),input.confirmed());
        return queued==null ? ResponseEntity.noContent().build() : ResponseEntity.accepted().body(queued);
    }

    @PostMapping("/admin/handles/{id}/suspend")
    ResponseEntity<DnsService.Receipt> suspend(@AuthenticationPrincipal Member actor, @PathVariable UUID id,
                                               @RequestBody DnsService.Suspension input) {
        var queued = service.suspend(actor,id,input); // Only administrators can address a specific claim.
        return queued==null ? ResponseEntity.noContent().build() : ResponseEntity.accepted().body(queued);
    }

    @GetMapping("/me/domain")
    DnsService.Status status(@AuthenticationPrincipal Member member) {
        return service.status(member); // The session is the sole source of account identity.
    }

    @PostMapping("/me/domain/preview")
    DnsService.Preview preview(@AuthenticationPrincipal Member member, @RequestBody DnsService.Choice choice,
                               HttpSession session) {
        var intent = service.preview(member, choice);
        session.setAttribute(KEY, intent); // The next preview replaces this one.
        return intent.preview(); // Never expose server-only authorization data.
    }

    @PutMapping("/me/domain")
    @ResponseStatus(HttpStatus.ACCEPTED)
    DnsService.Receipt confirm(@AuthenticationPrincipal Member member, @RequestBody DnsService.Confirmation proof,
                               HttpSession session) {
        var intent = (DnsService.Intent) session.getAttribute(KEY); // A missing preview is rejected.
        var result = service.confirm(member, intent, proof);
        session.removeAttribute(KEY); // The database revision also prevents concurrent replay.
        return result;
    }

    @ExceptionHandler({DnsService.Refusal.class, HttpMessageNotReadableException.class})
    ProblemDetail problem(Exception failure) {
        String code = failure instanceof DnsService.Refusal known ? known.code : "INVALID_DNS";
        var problem = ProblemDetail.forStatus(switch (code) {
            case "ACCESS_DENIED" -> HttpStatus.FORBIDDEN;
            case "REAUTH_REQUIRED" -> HttpStatus.PRECONDITION_REQUIRED;
            case "INVALID_DNS", "PREVIEW_REQUIRED", "CONFIRMATION_REQUIRED" -> HttpStatus.BAD_REQUEST;
            case "DNS_DISABLED", "DNS_INVENTORY" -> HttpStatus.SERVICE_UNAVAILABLE;
            case "DNS_CAPACITY" -> HttpStatus.TOO_MANY_REQUESTS;
            default -> HttpStatus.CONFLICT;
        });
        problem.setProperty("code", code); // Stable UI handling across translations.
        problem.setProperty("requestId", UUID.randomUUID().toString());
        return problem;
    }
}
