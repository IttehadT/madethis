/*
 * Spring routes the private CV endpoints here after host, session and CSRF checks.
 * @AuthenticationPrincipal reads the verified account from the security context.
 * Only the body of PUT carries data. A visitor cannot supply an owner in the URL.
 * Read bytes so the shared codec also sees duplicate keys and the precise size.
 * The service handles ownership, concurrency and shape validation in one transaction.
 * Return a stable error and the conflicting revision without reflecting personal data.
 */
package org.madethis.platform.cv;

import java.util.UUID;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;

@RestController
@RequestMapping("/api/v1/me")
class CvController {
    private final CvService service;
    private final PublicationService publishing;
    CvController(CvService service,PublicationService publishing) {
        this.service = service;
        this.publishing = publishing;
    }

    @GetMapping("/cv")
    CvService.Draft get(@AuthenticationPrincipal Member member) {
        return service.read(member.owner());
    }

    /** Only the signed-in owner can see the proposed projection before approval. */
    @GetMapping("/cv/preview")
    PublicationService.Preview preview(@AuthenticationPrincipal Member member) {
        return publishing.review(member);
    }

    // Separate paths make a withdrawal unambiguous even if the request body is malformed.
    @PostMapping(value="/cv/publish",consumes="application/json")
    PublicationService.Target publish(@AuthenticationPrincipal Member member,@RequestBody PublicationService.Decision decision) {
        return publishing.decide(member,decision,true);
    }

    record Decline(UUID id) {}

    /** An owner may dismiss a question without changing a live site. */
    @PostMapping(value="/cv/decline",consumes="application/json")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void decline(@AuthenticationPrincipal Member member,@RequestBody Decline decision) {
        publishing.decline(member,decision.id());
    }

    @PostMapping(value="/cv/unpublish",consumes="application/json")
    PublicationService.Target withdraw(@AuthenticationPrincipal Member member,@RequestBody PublicationService.Decision decision) {
        return publishing.decide(member,decision,false);
    }

    @PutMapping(value="/cv",consumes="application/json")
    CvService.Draft put(@AuthenticationPrincipal Member member, @RequestBody byte[] input) {
        return service.save(member.owner(),input);
    }

    record Upload(UUID id) {}

    // Receive raw bytes. No multipart name or user-provided filesystem path is needed.
    @PostMapping(value="/media",consumes={"image/jpeg","image/png","image/webp"})
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    Upload upload(@AuthenticationPrincipal Member member, @RequestBody byte[] data, @RequestHeader("Content-Type") String type) {
        return new Upload(service.upload(member.owner(),data,type));
    }

    @GetMapping(value="/media/{id}",produces="image/jpeg")
    ResponseEntity<byte[]> photo(@AuthenticationPrincipal Member member,@PathVariable UUID id) {
        return ResponseEntity.ok().header("Cache-Control","private, no-store").body(service.photo(member.owner(),id));
    }

    @DeleteMapping("/media/{id}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void discard(@AuthenticationPrincipal Member member,@PathVariable UUID id) {
        service.discard(member.owner(),id);
    }

    record Error(String code, Long latestRevision) {} // No submitted values.

    @ExceptionHandler({CvService.Problem.class,HttpMessageNotReadableException.class})
    ResponseEntity<Error> failure(Exception failure) {
        var problem = failure instanceof CvService.Problem p ? p : new CvService.Problem("INVALID_CV",null);
        int status = switch (problem.getMessage()) {
            case "REQUEST_UNAVAILABLE","SITE_CHANGED","VERSION_CONFLICT","PHOTO_UNAVAILABLE" -> 409;
            case "PHOTO_NOT_FOUND" -> 404;
            case "PHOTO_BUSY","PHOTO_LIMIT" -> 429;
            case "PHOTO_STORAGE" -> 503;
            case "ACCESS_DENIED" -> 403;
            case "SAVE_LIMIT" -> 429;
            case "CV_TOO_LARGE" -> 413;
            default -> 400;
        };
        return ResponseEntity.status(status).body(new Error(problem.getMessage(),problem.revision()));
    }
}
