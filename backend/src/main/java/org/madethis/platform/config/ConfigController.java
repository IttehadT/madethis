/*
 * This is where the browser's public configuration requests end up.
 * After the security filter approves a GET, Spring selects a method by path.
 * Both methods reuse data that Installation prepared once during startup.
 * The first returns the small PublicIdentity object for JSON serialization.
 * The second supplies reviewed image bytes and the appropriate HTTP headers.
 * A blank logo setting produces a normal 404 and the page uses text.
 * Neither route needs a database query or a session.
 */
package org.madethis.platform.config; // This class shares access to the package-private Installation type.

import org.springframework.http.ResponseEntity; // Carries a response status, headers and body together.
import org.springframework.web.bind.annotation.GetMapping; // Connects a Java method to a GET path.
import org.springframework.web.bind.annotation.RestController; // Asks Spring MVC to write return values into HTTP responses.

/** Anonymous, read-only HTTP contract. Spring injects only the approved public resources. */
@RestController // The @ sign attaches the imported annotation to this class.
class ConfigController { // The opening brace begins the controller's scope.
    private final PublicIdentity identity; // private restricts access. final keeps this reference fixed.
    private final Installation.Logo logo; // Logo is a nested record declared inside Installation.

    // Spring calls this once when it creates the controller. Later requests reuse the same fields.
    // A constructor has the class name and no return type. Spring provides the arguments.
    ConfigController(PublicIdentity identity, Installation.Logo logo) {
        this.identity = identity; // this.identity refers to the field. identity on the right is the parameter.
        this.logo = logo; // Retain the prepared asset for later GET requests.
    }

    @GetMapping("/api/v1/config") // Only a GET at this exact URL maps to configuration().
    PublicIdentity configuration() { // PublicIdentity is the return type. Empty parentheses mean no parameters.
        return identity; // Spring serializes this record into the JSON Angular reads.
    }

    /** Serve SVG in a sandbox even if a visitor navigates directly to the image URL. */
    @GetMapping(Installation.LOGO_PATH) // Reuse the same constant that generated the browser's logo URL.
    ResponseEntity<byte[]> logo() { // The angle brackets specify that the response body contains raw bytes.
        if (logo.bytes().length == 0) { // bytes() reads a record component. An empty array means text branding.
            return ResponseEntity.notFound().build(); // Produce HTTP 404 without an image body.
        }
        return ResponseEntity.ok() // Start a successful response and attach headers on the following lines.
                .header("Content-Type", logo.contentType()) // Tell browsers whether these bytes are SVG or PNG.
                // Block external content and sandbox direct navigation.
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(logo.bytes()); // Finish the response with the stored image bytes.
    }
}
