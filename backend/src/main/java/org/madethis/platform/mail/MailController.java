/*
 * Private mail settings use Spring's authenticated session and CSRF proof.
 * Never accept the owner, a rule ID or a verified flag from the client.
 * A destination request reserves capacity before any external side effect.
 * Activation checks the exact revision that the owner reviewed.
 * Local verification can only run against the local provider.
 * Convert known errors to stable codes. Never echo a message or address.
 */
package org.madethis.platform.mail;

import java.util.UUID;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController // Spring serializes return values directly into the private HTTP response.
@RequestMapping("/api/v1/me")
class MailController {
    private final MailRouting routing;
    private final MailReader reader;
    private final Compose compose;
    private final Outbox outbox;
    MailController(MailRouting routing,MailReader reader,Compose compose,Outbox outbox) {
        this.routing=routing;
        this.reader=reader;
        this.compose=compose;
        this.outbox=outbox;
    }

    // The principal comes from Spring Security. A client can name a retry key, never the owner.
    @PostMapping("/mail/send")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Outbox.Receipt send(@AuthenticationPrincipal Member user,@RequestHeader("Idempotency-Key") UUID key,
                        @RequestBody Outbox.Request input) {
        return outbox.queue(user,key,input);
    }

    @PostMapping("/mail/preview")
    Compose.Review review(@AuthenticationPrincipal Member user,@RequestBody Compose.Draft draft) {
        return compose.review(user,draft);
    }

    @PostMapping("/email/sample")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void sample(@AuthenticationPrincipal Member user) { reader.sample(user); }

    // Query parameters are optional. Spring converts them to integers before calling our service.
    @GetMapping("/mail")
    MailReader.Page list(@AuthenticationPrincipal Member user,@RequestParam(defaultValue="inbox") String folder,
                         @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return reader.list(user,folder,page,size);
    }

    @GetMapping("/mail/{id}")
    Mailbox.Message open(@AuthenticationPrincipal Member user,@PathVariable UUID id) {
        return reader.open(user,id);
    }

    // Nullable Boolean distinguishes a missing field from an explicit "mark unread".
    record Read(Boolean read) {}
    record Delete(boolean confirmed) {}
    @PatchMapping("/mail/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@AuthenticationPrincipal Member user,@PathVariable UUID id,@RequestBody Read body) {
        reader.change(user,id,body.read(),false);
    }

    @DeleteMapping("/mail/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Member user,@PathVariable UUID id,@RequestBody Delete body) {
        if (!body.confirmed()) throw new Mailbox.Problem("CONFIRMATION_REQUIRED");
        reader.change(user,id,null,true);
    }

    @GetMapping("/email")
    MailRouting.State state(@AuthenticationPrincipal Member member) {
        return routing.state(member); // Only the signed-in account.
    }

    record Destination(String destination) {}

    @PostMapping("/email/destination")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void begin(@AuthenticationPrincipal Member member,@RequestBody Destination input) {
        routing.begin(member,input.destination());
    }

    @PostMapping("/email/simulate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void verify(@AuthenticationPrincipal Member member) { routing.simulate(member); }

    @PutMapping("/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void enable(@AuthenticationPrincipal Member member,@RequestBody MailRouting.Confirmation input) {
        routing.decide(member,input,true);
    }

    @DeleteMapping("/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void disable(@AuthenticationPrincipal Member member,@RequestBody MailRouting.Confirmation input) {
        routing.decide(member,input,false);
    }

    // A ProblemDetail is a structured HTTP error. Keep the internal exception out of the response.
    @ExceptionHandler({Mailbox.Problem.class,HttpMessageNotReadableException.class})
    ProblemDetail rejected(Exception error) {
        String code=error instanceof Mailbox.Problem issue ? issue.code : "INVALID_INPUT";
        var problem=ProblemDetail.forStatus(switch(code) {
            case "MAIL_NOT_FOUND","UNAVAILABLE" -> HttpStatus.NOT_FOUND;
            case "VERIFICATION_LIMIT","MAIL_CAPACITY","SEND_LIMIT" -> HttpStatus.TOO_MANY_REQUESTS;
            case "REAUTH_REQUIRED" -> HttpStatus.PRECONDITION_REQUIRED;
            case "ROUTING_UNAVAILABLE","SENDING_DISABLED" -> HttpStatus.SERVICE_UNAVAILABLE;
            case "INACTIVE","NO_HANDLE","ROUTE_CONFLICT","MAIL_DISABLED","KEY_CONFLICT","MAIL_FULL" -> HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_REQUEST;
        });
        problem.setProperty("code",code);
        problem.setProperty("requestId",UUID.randomUUID().toString());
        return problem;
    }
}
