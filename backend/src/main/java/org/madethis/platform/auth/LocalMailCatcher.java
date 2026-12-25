/*
 * This development inbox receives generated messages without opening a mail connection.
 * Its queue lives in the Java process, so restarting the backend clears it.
 * We keep at most twenty previews and expire each after thirty minutes.
 * A synchronized method allows either a sender or a reader to use the queue at once.
 * The small controller below exposes plain text only on the private development route.
 * Spring creates neither the inbox nor its controller in production.
 * Treat everything in this inbox as sensitive and use synthetic accounts only.
 */
package org.madethis.platform.auth; // The development view stays next to the account mail contract.

import java.time.Clock; // A replaceable time source makes expiry testable without waiting.
import java.time.Instant; // Store the exact moment after which a preview disappears.
import java.util.ArrayDeque; // Keep previews in insertion order.
import java.util.List; // Return a snapshot without exposing the mutable queue.
import java.util.stream.Collectors; // Join several plain text previews into one response.

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty; // Check the runtime mode at startup.
import org.springframework.http.MediaType; // Prevent browsers from interpreting mail text as a web page.
import org.springframework.stereotype.Component; // Register the local implementation with Spring.
import org.springframework.web.bind.annotation.GetMapping; // Map the single read-only route.
import org.springframework.web.bind.annotation.RestController; // Return the method result directly in the response.

@Component // The service asks for AccountMailSender and receives this implementation locally.
@ConditionalOnProperty(name = "APP_ENV", havingValue = "local") // Production must never capture raw links.
final class LocalMailCatcher implements AccountMailSender {
    private record Preview(Message message, Instant expires) {} // Pair one mail with its viewing deadline.
    private final ArrayDeque<Preview> inbox = new ArrayDeque<>(); // Initially there are no previews.
    private final Clock clock; // Both insertion and expiry use this clock.

    LocalMailCatcher() { // Spring uses this default constructor in development.
        this(Clock.systemUTC()); // Delegate to the same constructor that tests use.
    }

    LocalMailCatcher(Clock clock) {
        this.clock = clock; // Tests can move this clock without sleeping.
    }

    /** Accept a preview without DNS, SMTP or an external API. */
    @Override
    public synchronized Receipt send(Message message) {
        prune(); // Discard expired mail before enforcing the size limit.
        if (inbox.size() >= 20) inbox.removeFirst(); // Make space by dropping the oldest preview.
        inbox.addLast(new Preview(message, clock.instant().plusSeconds(1800))); // Thirty minutes of local access.
        return new Receipt(Status.CAPTURED); // Distinguish a local capture from provider acceptance.
    }

    synchronized List<Message> messages() {
        prune(); // Check expiry even when no other message arrived.
        return inbox.stream().map(Preview::message).toList(); // :: selects the message accessor on each preview.
    }

    private void prune() {
        Instant now = clock.instant(); // A deadline equal to now has expired.
        while (!inbox.isEmpty() && !inbox.getFirst().expires().isAfter(now)) {
            inbox.removeFirst(); // All previews have the same lifetime, so the oldest expires first.
        }
    }
}

/** BrowserSessionFilter and Spring Security both restrict this route to direct local tool requests. */
@RestController // Keep HTTP formatting separate from storing previews.
@ConditionalOnProperty(name = "APP_ENV", havingValue = "local")
class LocalMailController {
    private final LocalMailCatcher catcher; // This controller cannot call a remote transport.

    LocalMailController(LocalMailCatcher catcher) {
        this.catcher = catcher; // Spring injects the same queue that the service writes to.
    }

    @GetMapping(path = "/dev/mail", produces = MediaType.TEXT_PLAIN_VALUE) // No write or send route.
    String preview() {
        return catcher.messages().stream() // Format the current snapshot without changing any link.
                .map(mail -> "To: " + mail.to() + "\n" + mail.text()) // Subject is already in the plain text.
                .collect(Collectors.joining("\n\n---\n\n")); // An empty queue yields an empty response.
    }
}
