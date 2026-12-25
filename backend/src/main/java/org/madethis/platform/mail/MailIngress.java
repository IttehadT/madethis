/*
 * This API is reachable only through the separate Worker security chain.
 * Resolve uses the exact envelope recipient rather than a message's To header.
 * Require the same event and route revision on ingestion and forwarding updates.
 * A bounded read detects oversize streams even if Content-Length is absent.
 * Return stable statuses only. A disabled alias must never return a destination.
 * Temporary failures propagate to the Worker without returning personal data.
 */
package org.madethis.platform.mail;

import java.io.IOException;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/mail")
class MailIngress {
    private final Inbound inbound;
    MailIngress(Inbound inbound) { this.inbound=inbound; }

    @PostMapping("/resolve")
    Inbound.Route resolve(@RequestHeader("X-Event-Id") UUID event,@RequestHeader("X-Envelope-To") String recipient) {
        return inbound.resolve(event,recipient);
    }

    @PostMapping("/inbound")
    Inbound.Result ingest(@RequestHeader("X-Event-Id") UUID event,@RequestHeader("X-Envelope-To") String recipient,
            @RequestHeader("X-Route-Revision") long revision,@RequestHeader("X-Envelope-From") String sender,
            @RequestHeader(value="X-Oversize",defaultValue="false") boolean oversize,HttpServletRequest request)
            throws IOException {
        byte[] raw=request.getInputStream().readNBytes(2097153); // Read each byte once, with one sentinel byte.
        if (raw.length>2097152 || oversize && raw.length>0) throw new Mailbox.Problem("MAIL_TOO_LARGE");
        return inbound.receive(event,recipient,revision,sender,raw,oversize);
    }

    @PostMapping("/forward-status")
    Inbound.Result status(@RequestHeader("X-Event-Id") UUID event,@RequestHeader("X-Envelope-To") String recipient,
            @RequestHeader("X-Route-Revision") long revision,@RequestHeader("X-Forward-State") String action) {
        return inbound.status(event,recipient,revision,action);
    }

    @ExceptionHandler(Mailbox.Problem.class)
    ResponseEntity<Void> refusal(Mailbox.Problem problem) {
        return ResponseEntity.status(switch (problem.code) {
            case "INACTIVE" -> 410; // Only confirmed inactive aliases warrant a permanent rejection.
            case "MAIL_TOO_LARGE" -> 413;
            default -> 409;
        }).build();
    }
}
