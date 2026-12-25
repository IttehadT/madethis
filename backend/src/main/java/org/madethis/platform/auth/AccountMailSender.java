/*
 * AccountMailService prepares one fixed-purpose email and chooses one recipient.
 * This interface describes the small part that can vary between installations.
 * Local development captures a message. The live adapter submits it to Resend.
 * Each implementation returns the same short list of possible outcomes.
 * A successful submission means the provider took responsibility for the message.
 * Only a later delivery event could prove that it reached someone's inbox.
 * Keep this contract inside auth so other features cannot use it for correspondence.
 */
package org.madethis.platform.auth; // Package access limits the callers of this interface.

import java.util.UUID; // An opaque ID connects a reservation to a delivery outcome.

interface AccountMailSender { // Each implementation supplies the send method below.
    /** A record automatically provides accessors such as to() and subject(). */
    record Message(UUID requestId, String from, String to, String subject, String text, String html) {
        @Override // The generated record representation would include the secret link and recipient.
        public String toString() {
            return "Account notification " + requestId; // Even accidental string conversion stays safe.
        }
    }

    // These are the only final delivery states allowed by the database constraint.
    enum Status { CAPTURED, ACCEPTED, REJECTED, THROTTLED, UNKNOWN }

    /** Only throttling carries a delay. An uncertain response must never trigger an automatic resend. */
    record Receipt(Status status, int pauseSeconds) {
        Receipt(Status status) { // A second constructor lets callers omit the delay for ordinary results.
            this(status, 0); // Delegate to the two-argument record constructor.
        }
    }

    default boolean enabled() { // Local capture is always available. Live delivery has extra checks.
        return true;
    }

    /** Make one attempt outside the database transaction and discard the provider's reply body. */
    Receipt send(Message message);
}
