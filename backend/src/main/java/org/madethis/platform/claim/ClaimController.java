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
        return claims.claim(member.owner(), input.handle()); // Use the principal for the account ID.
    }

    @ExceptionHandler({ClaimService.Rejected.class, HttpMessageNotReadableException.class})
    ProblemDetail rejected(Exception failure) {
        // Never expose a parser message, SQL detail or the winning user's identity.
        String code = failure instanceof ClaimService.Rejected refusal ? refusal.code : "INVALID_HANDLE";
        var status = switch (code) { // Convert a business outcome into its HTTP status.
            case "INVALID_HANDLE" -> HttpStatus.BAD_REQUEST;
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
}
