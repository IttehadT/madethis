/*
 * The mailbox owner chooses the first password after receiving a verification link.
 * This prevents someone else from choosing a password before the owner arrives.
 * Guest requests enter a small queue before any address lookup happens.
 * The immediate answer therefore has the same shape for new and existing users.
 * Only addresses enter the queue. Passwords and bearer links stay out of it.
 * The worker commits any new pending user before asking the mail service to deliver.
 * A restart drops queued work. A person can ask for another link safely.
 */
package org.madethis.platform.auth; // Internal account workflow.

import java.util.UUID; // Stable identifiers for accounts.
import java.util.concurrent.ArrayBlockingQueue; // A hard upper limit on waiting requests.
import java.util.concurrent.RejectedExecutionException; // A full queue rejects new work immediately.
import java.util.concurrent.ThreadPoolExecutor; // Run the mail lookup outside the HTTP request.
import java.util.concurrent.TimeUnit; // Set the worker idle period.

import jakarta.annotation.PreDestroy; // Stop the worker when Spring closes.
import org.slf4j.LoggerFactory; // Only fixed failure codes reach operational logs.
import org.springframework.core.env.Environment; // Production registration requires explicit opt-in.
import org.springframework.http.HttpStatus; // Report installation-wide unavailability safely.
import org.springframework.stereotype.Service; // Application rules live here.
import org.springframework.transaction.support.TransactionTemplate; // Separate database work from delivery.
import org.springframework.web.server.ResponseStatusException; // A safe HTTP status without request data.

@Service
class RegistrationService {
    enum Request { REGISTER, RESEND, FORGOT } // The server chooses the action from the endpoint.

    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), Thread.ofPlatform().daemon().name("account-mail").factory());
    private final AccountRepository users; // Read and change the account row.
    private final PasswordPolicy passwords; // Apply shared throttling and encoding.
    private final AccountTokens tokens; // Redeem a purpose-bound token.
    private final AccountMailService mail; // Only this service may issue and send links.
    private final TransactionTemplate transactions; // Commit each short unit of work independently.
    private final boolean signup; // A deployment can close new registrations.

    RegistrationService(AccountRepository users, PasswordPolicy passwords, AccountTokens tokens,
                        AccountMailService mail, TransactionTemplate transactions, Environment env) {
        this.users = users; // Constructor injection keeps dependencies visible.
        this.passwords = passwords;
        this.tokens = tokens;
        this.mail = mail;
        this.transactions = transactions;
        signup = env.getProperty("SIGNUP_ENABLED", Boolean.class, "local".equals(env.getProperty("APP_ENV")));
    }

    /** Validate and enqueue only. An accepted request makes no promise about account existence. */
    void request(Request action, String input, String peer) {
        if ((action != Request.FORGOT && (!signup || !users.admitting())) || !mail.available()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE); // Recovery survives closed registration.
        }
        passwords.admit(peer); // Slow abusive submissions even when no matching user exists.
        String email = PasswordPolicy.address(input); // Reject malformed email before spending queue space.
        try {
            worker.execute(() -> deliver(action, email, peer)); // Return immediately after successful admission.
        } catch (RejectedExecutionException full) {
            throw PasswordPolicy.busy(); // Never run mail work inline when the queue fills.
        }
    }

    private void deliver(Request action, String email, String peer) {
        try {
            if (action == Request.FORGOT) {
                users.verified(email).ifPresent(id -> mail.request(id, AccountTokens.Purpose.RESET_PASSWORD, peer));
                return; // No recovery path creates a new account.
            }
            if (!users.admitting()) return; // A pause may have started while the request was queued.
            var owner = transactions.execute(tx -> users.pending(email, action == Request.REGISTER));
            owner.ifPresent(id -> { // Empty includes an existing verified owner and an unknown resend.
                if (!mail.request(id, AccountTokens.Purpose.VERIFY_EMAIL, peer)) {
                    users.discardUnused(id); // Avoid accumulating pending rows on denied requests.
                }
            });
        } catch (RuntimeException failure) {
            LoggerFactory.getLogger(getClass()).warn("account_mail worker_failed"); // No personal exception text.
        }
    }

    /** Only the explicit POST consumes a proof and installs the first password. */
    void confirm(String proof, String raw, String peer) {
        if (!signup || !users.admitting()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        passwords.admit(peer); // Count malformed and repeated submissions.
        String encoded = passwords.encode(raw); // Expensive work happens before opening the transaction.
        transactions.executeWithoutResult(tx -> {
            UUID id = tokens.consume(proof, AccountTokens.Purpose.VERIFY_EMAIL)
                    .orElseThrow(PasswordPolicy::invalid); // An invalid link cannot change a user.
            users.activate(id, encoded); // A uniqueness failure also rolls back consumption.
            users.invalidateLinks(id); // Retire all outstanding verification links for this account.
        });
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow(); // No queued data is written to disk during shutdown.
    }
}
