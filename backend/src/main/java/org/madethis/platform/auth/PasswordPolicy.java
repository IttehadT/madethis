/*
 * This component owns the password rules and limits expensive work.
 * Each Argon2id operation occupies about 19 MiB of working memory.
 * A semaphore provides two permits for simultaneous requests.
 * A second limit slows repeated credential submissions from the same peer.
 * Passwords are never trimmed. Spaces can be meaningful in a passphrase.
 * Spring creates an independent random salt and includes it in the stored encoding.
 * The raw password lives only for the duration of the operation.
 */
package org.madethis.platform.auth; // Shared by confirmation, sign-in and recovery.

import java.time.Instant; // Read the current rate-limit window.
import java.util.HashMap; // Store only a bounded set of short-lived counters.
import java.util.Map; // Map a network peer to its recent request count.
import java.util.concurrent.Semaphore; // Bound the number of concurrent calculations.
import java.util.function.Supplier; // Pass the calculation as a deferred operation.

import org.springframework.http.HttpStatus; // Safe response codes for invalid inputs or capacity.
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder; // Spring handles salts and verification.
import org.springframework.stereotype.Component; // One shared policy per process.
import org.springframework.web.server.ResponseStatusException; // Turn failures into controlled HTTP errors.

@Component
final class PasswordPolicy {
    // Parameters are salt bytes, digest bytes, parallelism, memory in KiB and iterations.
    private final Argon2PasswordEncoder encoder = new Argon2PasswordEncoder(16, 32, 1, 19 * 1024, 2);
    private final Semaphore slots = new Semaphore(2); // At most two hashes in parallel.
    private final String dummy = encoder.encode(java.util.UUID.randomUUID().toString()); // Equal work for unknown users.
    private final Map<String, Integer> requests = new HashMap<>(); // Never use passwords as keys.
    private long minute; // All entries belong to this minute.

    static String address(String input) {
        String email = input == null ? "" : input.strip(); // Trim only surrounding email whitespace.
        if (!AccountMailService.validAddress(email)) throw invalid(); // Reject lists and malformed addresses.
        return email; // Preserve delivery casing. PostgreSQL derives the comparison key.
    }

    static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST); // Never reflect a submitted secret.
    }

    static ResponseStatusException busy() {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS); // The caller may try later.
    }

    synchronized void admit(String peer) {
        long now = Instant.now().getEpochSecond() / 60; // A fixed UTC minute.
        if (minute != now) {
            requests.clear(); // Expire every prior counter together.
            minute = now;
        }
        int used = requests.getOrDefault(peer, 0); // An unseen peer starts at zero.
        if (used >= 12 || (used == 0 && requests.size() >= 2048)) throw busy(); // Bound CPU and memory.
        requests.put(peer, used + 1); // Count failed attempts too.
    }

    String encode(String raw) {
        int size = raw == null ? 0 : raw.codePointCount(0, raw.length()); // Count Unicode code points.
        if (size < 12 || size > 128) throw invalid(); // Enforce the server policy even for direct API clients.
        return work(() -> encoder.encode(raw)); // The lambda waits until we hold a permit.
    }

    boolean matches(String raw, String encoded) {
        if (raw == null || raw.length() > 256) return false; // Bound input even on failed logins.
        boolean match = work(() -> encoder.matches(raw, encoded == null ? dummy : encoded));
        return encoded != null && match; // Dummy work can never authenticate anyone.
    }

    private <T> T work(Supplier<T> task) {
        if (!slots.tryAcquire()) throw busy(); // Avoid blocking a queue of web threads.
        try {
            return task.get(); // T is the type of result supplied by this calculation.
        } finally {
            slots.release(); // Always return capacity, including when an exception escapes.
        }
    }
}
