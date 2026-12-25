/*
 * update: Translate the handles HTTP contract into calls to ClaimService.
 * Spring Security checks the application host before this controller runs.
 * The public search receives one query parameter, never an owner.
 * A repeated parameter is ambiguous and gets a bad-request response.
 * Returning a record lets Spring serialize only the declared fields.
 * No session is required to search and no name is reserved by a GET.
 * The browser guard limits requests before they reach the database.
 */
package org.madethis.platform.claim; // Keep HTTP handling close to the service.

import java.util.UUID; // New correlation value for each rejected operation.
import org.madethis.platform.auth.AccountSessions.Member; // The server-side principal.
import org.springframework.security.core.annotation.AuthenticationPrincipal; // Extract that principal.
import org.springframework.http.ProblemDetail; // Standard HTTP problem representation.
import org.springframework.http.converter.HttpMessageNotReadableException; // Invalid or missing JSON.
import org.springframework.web.bind.annotation.ExceptionHandler; // Convert known failures safely.
import org.springframework.web.bind.annotation.PostMapping; // A write requires a POST.
import org.springframework.web.bind.annotation.RequestBody; // Deserialize only the declared fields.
import org.springframework.web.bind.annotation.ResponseStatus; // Explicit 201 on creation.
import jakarta.servlet.http.HttpServletRequest; // Inspect repeated query parameters without splitting commas.
import org.springframework.http.ResponseEntity; // Public pages select a status and a fixed HTML body.
import org.springframework.web.bind.annotation.RequestAttribute; // Read a server-generated value from the filter.
import org.springframework.http.HttpStatus; // Standard response codes.
import org.springframework.web.bind.annotation.GetMapping; // Route read requests.
import org.springframework.web.bind.annotation.RestController; // Convert return values to JSON.

@RestController // Register these methods with Spring MVC.
class ClaimController {
    private final ClaimService claims; // The service owns validation and lookup.

    ClaimController(ClaimService claims) {
        this.claims = claims; // Spring supplies the existing service object.
    }

    @GetMapping("/api/v1/handles/availability") // Public, rate-limited and read-only.
    ClaimService.Availability search(HttpServletRequest request) {
        String[] inputs = request.getParameterValues("handle"); // Missing yields null, duplicates yield several strings.
        if (inputs == null || inputs.length != 1) throw new ClaimService.Rejected("INVALID_HANDLE");
        return claims.search(inputs[0]); // Java arrays start at index zero.
    }

    /** The body contains a suggestion only. No owner ID can be bound from JSON. */
    record Candidate(String handle) {}

    @PostMapping("/api/v1/handles") // Spring Security has already checked session, origin and CSRF.
    @ResponseStatus(HttpStatus.CREATED) // A 201 tells the browser this write won.
    ClaimService.Website claim(@AuthenticationPrincipal Member member, @RequestBody Candidate input) {
        return claims.claim(member, input.handle()); // Use the principal for the account ID.
    }

    @ExceptionHandler({ClaimService.Rejected.class, HttpMessageNotReadableException.class})
    ProblemDetail rejected(Exception failure) {
        // Never expose a parser message, SQL detail or the winning user's identity.
        String code = failure instanceof ClaimService.Rejected refusal ? refusal.code : "INVALID_HANDLE";
        var status = switch (code) { // Convert a business outcome into its HTTP status.
            case "ACCESS_DENIED" -> HttpStatus.FORBIDDEN;
            case "REAUTH_REQUIRED" -> HttpStatus.PRECONDITION_REQUIRED;
            case "INVALID_HANDLE", "CONFIRMATION_REQUIRED" -> HttpStatus.BAD_REQUEST;
            case "CLAIM_LIMIT" -> HttpStatus.TOO_MANY_REQUESTS;
            default -> HttpStatus.CONFLICT;
        };
        var problem = ProblemDetail.forStatus(status); // Spring fills in the standard title.
        problem.setProperty("code", code); // Clients branch on a stable code.
        problem.setProperty("requestId", UUID.randomUUID().toString()); // No sensitive data in this identifier.
        return problem; // Spring writes application/problem+json.
    }

    @GetMapping("/api/v1/me") // The server resolves "me" from the session on every request.
    ClaimService.Dashboard dashboard(@AuthenticationPrincipal Member member) {
        return claims.dashboard(member.owner()); // No URL parameter can override this identity.
    }

    /** No interpolation, scripts, account links, cookies or personalized content on an unpublished page. */
    @GetMapping(value = "/", produces = "text/html")
    ResponseEntity<String> publicPage(@RequestAttribute("hostedHandle") String key) {
        boolean hosted = claims.hosted(key); // Look up only the validated label, never a query parameter.
        var status = hosted ? HttpStatus.OK : HttpStatus.NOT_FOUND; // Unknown and inactive sites look alike.
        String message = hosted ? "This site has not been published yet." : "Site unavailable.";
        // A constant document with only a server-chosen message reveals nothing about the owner.
        return ResponseEntity.status(status)
                .header("X-Robots-Tag", "noindex, nofollow") // Keep temporary pages out of search results.
                .header("Content-Security-Policy", "default-src 'none'; base-uri 'none'; frame-ancestors 'none'")
                .header("Cache-Control", "no-store") // Recheck ownership on the next visit.
                .body("""
                        <!doctype html>
                        <html lang="en"><head><meta charset="utf-8">
                        <meta name="viewport" content="width=device-width, initial-scale=1">
                        <title>Website status</title></head>
                        <body><main><h1>%s</h1></main></body></html>
                        """.formatted(message)); // Only the two constant strings above can fill this slot.
    }

    /** A stale dashboard cannot accidentally release a different name. */
    record Release(String handle, boolean confirmed) {}

    @PostMapping("/api/v1/me/handle/release") // State changes require a same-origin POST and CSRF proof.
    @ResponseStatus(HttpStatus.NO_CONTENT) // A successful response contains no personal information.
    void release(@AuthenticationPrincipal Member member, @RequestBody Release input) {
        claims.release(member, input.handle(), input.confirmed()); // No ownership selector in the body.
    }
}
