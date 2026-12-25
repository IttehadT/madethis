/*
 * Angular calls these endpoints using a server session and a fresh CSRF proof.
 * Each request record lists only the fields the client may provide.
 * The network peer comes from the servlet container and never from a form.
 * An accepted email request stays generic even when the address already exists.
 * A successful confirmation returns an empty body and does not log a visitor in.
 * Error responses contain a safe status and a title without submitted values.
 * Account records and encoded passwords are never serialized into responses.
 */
package org.madethis.platform.auth; // Spring discovers this controller under the application package.

import jakarta.servlet.http.HttpServletRequest; // Trusted servlet details for the current request.
import jakarta.servlet.http.HttpServletResponse; // Persist the authenticated session.
import org.springframework.security.core.annotation.AuthenticationPrincipal; // Extract Spring's trusted owner.
import org.springframework.http.HttpStatus; // Named HTTP status codes.
import org.springframework.http.ProblemDetail; // Standard structured problem responses.
import org.springframework.http.converter.HttpMessageNotReadableException; // Malformed input gets a generic error.
import org.springframework.dao.DuplicateKeyException; // Concurrent account collisions are expected conflicts.
import org.springframework.web.bind.annotation.*; // Map routes, request bodies and safe exceptions.
import org.springframework.web.server.ResponseStatusException; // A service can signal a controlled failure.

@RestController
@RequestMapping("/api/v1/auth") // Shared prefix keeps the security allowlist easy to review.
class AccountController {
    record Address(String email) {
        @Override public String toString() { return "[private address]"; } // Avoid accidental personal data in logs.
    }
    record Proof(String token, String password) {
        @Override public String toString() { return "[private proof]"; } // Never stringify a secret.
    }

    private final RegistrationService registration; // The controller owns no account state.

    private final AccountSessions sessions; // Shared session service for all credentials.
    record Credentials(String email, String password) {
        @Override public String toString() { return "[private credentials]"; }
    }

    private final AccountSettings settings; // Checks ownership and recent authentication.

    AccountController(RegistrationService registration, AccountSessions sessions, AccountSettings settings) {
        this.settings = settings;
        this.sessions = sessions; // No password or credential state is kept in the controller.
        this.registration = registration; // Spring injects the tested service.
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.ACCEPTED) // 202 means queued for processing.
    void register(@RequestBody Address body, HttpServletRequest request) {
        registration.request(RegistrationService.Request.REGISTER, body.email(), request.getRemoteAddr());
    }

    @PostMapping("/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void resend(@RequestBody Address body, HttpServletRequest request) {
        registration.request(RegistrationService.Request.RESEND, body.email(), request.getRemoteAddr());
    }

    @PostMapping("/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT) // 204 means the transaction committed.
    void confirm(@RequestBody Proof body, HttpServletRequest request) {
        registration.confirm(body.token(), body.password(), request.getRemoteAddr());
    }

    @PostMapping("/login")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void login(@RequestBody Credentials body, HttpServletRequest request, HttpServletResponse response) {
        sessions.login(body.email(), body.password(), request, response); // Rotate only after authentication.
    }

    record Start(String provider, String action, Boolean alternate) {} // Boxed Boolean permits an omitted choice.

    @GetMapping("/providers")
    java.util.List<String> providers() {
        return sessions.availableProviders(); // An empty list hides disabled provider choices.
    }

    @PostMapping("/provider/start")
    LocalAuthorization.Challenge start(@RequestBody Start body, @AuthenticationPrincipal AccountSessions.Member member,
                                       HttpServletRequest request) {
        return sessions.begin(body.provider(), body.action(), Boolean.TRUE.equals(body.alternate()), member, request);
    }

    @PostMapping("/provider/finish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void finish(@RequestBody LocalAuthorization.Reply body, @AuthenticationPrincipal AccountSessions.Member member,
                HttpServletRequest request, HttpServletResponse response) {
        sessions.finish(body, member, request, response); // A callback cannot select its own owner or subject.
    }

    @GetMapping("/me")
    AccountSettings.Profile me(@AuthenticationPrincipal AccountSessions.Member member) {
        return settings.profile(member); // Only the server supplies the owner.
    }

    record Password(String password) {
        @Override public String toString() { return "[private password]"; }
    }
    record Confirmation(String token) {
        @Override public String toString() { return "[private link]"; }
    }
    record Method(String provider) {} // A provider name can identify one of the owner's linked methods.
    record Revocation(java.util.UUID grant) {} // A public handle, never a cookie.

    @PostMapping("/reauth")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void recheck(@AuthenticationPrincipal AccountSessions.Member member, @RequestBody Password body,
                 HttpServletRequest request) {
        settings.reauthenticate(member, body.password(), request.getRemoteAddr());
    }

    @PostMapping("/unlink")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlink(@AuthenticationPrincipal AccountSessions.Member member, @RequestBody Method body) {
        settings.unlink(member, body.provider()); // A user cannot choose the owner.
    }

    @PostMapping("/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void email(@AuthenticationPrincipal AccountSessions.Member member, @RequestBody Address body,
               HttpServletRequest request) {
        settings.requestEmail(member, body.email(), request.getRemoteAddr());
    }

    @PostMapping("/email/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void emailConfirmed(@AuthenticationPrincipal AccountSessions.Member member, @RequestBody Confirmation body) {
        settings.confirmEmail(member, body.token()); // Target email is read from the pending change.
    }

    @PostMapping("/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@AuthenticationPrincipal AccountSessions.Member member, @RequestBody Revocation body) {
        settings.revoke(member, body.grant()); // Both account and grant are checked.
    }

    @PostMapping("/forgot")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void forgot(@RequestBody Address body, HttpServletRequest request) {
        registration.request(RegistrationService.Request.FORGOT, body.email(), request.getRemoteAddr());
    }

    @PostMapping("/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset(@RequestBody Proof body, HttpServletRequest request) {
        sessions.reset(body.token(), body.password(), request.getRemoteAddr()); // No automatic login after reset.
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail status(ResponseStatusException problem) {
        return ProblemDetail.forStatus(problem.getStatusCode()); // Exclude causes and untrusted messages.
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail malformed() {
        return ProblemDetail.forStatus(HttpStatus.BAD_REQUEST); // JSON parsing details might include credentials.
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ProblemDetail conflict() {
        return ProblemDetail.forStatus(HttpStatus.CONFLICT); // Do not identify the existing owner.
    }
}
