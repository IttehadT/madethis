/*
 * Spring routes the private CV endpoints here after host, session and CSRF checks.
 * @AuthenticationPrincipal reads the verified account from the security context.
 * Only the body of PUT carries data. A visitor cannot supply an owner in the URL.
 * Read bytes so the shared codec also sees duplicate keys and the precise size.
 * The service handles ownership, concurrency and shape validation in one transaction.
 * Return a stable error and the conflicting revision without reflecting personal data.
 */
package org.madethis.platform.cv;

import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;

@RestController
@RequestMapping("/api/v1/me/cv")
class CvController {
    private final CvService service;
    CvController(CvService service) { this.service = service; }

    @GetMapping
    CvService.Draft get(@AuthenticationPrincipal Member member) {
        return service.read(member.owner());
    }

    @PutMapping(consumes="application/json")
    CvService.Draft put(@AuthenticationPrincipal Member member, @RequestBody byte[] input) {
        return service.save(member.owner(),input);
    }

    record Error(String code, Long latestRevision) {}

    @ExceptionHandler({CvService.Problem.class,HttpMessageNotReadableException.class})
    ResponseEntity<Error> failure(Exception failure) {
        var problem = failure instanceof CvService.Problem p ? p : new CvService.Problem("INVALID_CV",null);
        int status = switch (problem.getMessage()) {
            case "VERSION_CONFLICT" -> 409;
            case "ACCESS_DENIED" -> 403;
            case "SAVE_LIMIT" -> 429;
            case "CV_TOO_LARGE" -> 413;
            default -> 400;
        };
        return ResponseEntity.status(status).body(new Error(problem.getMessage(),problem.revision()));
    }
}
