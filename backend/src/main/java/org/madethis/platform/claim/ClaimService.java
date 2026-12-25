/*
 * This service combines handle policy with the current database state.
 * The web controller deals only with the incoming HTTP request.
 * A future authenticated MCP tool can ask the same service about a label.
 * An invalid suggestion stops here without an unnecessary database lookup.
 * The response carries exactly three public fields.
 * The caller cannot infer who owns an unavailable name or why it is blocked.
 * Availability is advisory and gives the caller no rights over the name.
 */
package org.madethis.platform.claim; // Group the public rules with their storage.

import org.springframework.stereotype.Service; // Mark a reusable business operation.

@Service // Spring injects the repository into the constructor below.
public class ClaimService {
    private final ClaimRepository names; // The only SQL collaborator for search.

    ClaimService(ClaimRepository names) {
        this.names = names; // this refers to the service object being constructed.
    }

    /** A record groups immutable fields. An invalid suggestion has no canonical handle. */
    public record Availability(boolean valid, String handle, boolean available) {}

    /** Check one raw suggestion without reserving anything or returning private data. */
    public Availability search(String input) {
        var key = HandlePolicy.normalize(input); // Optional contains a key only if policy accepted it.
        if (key.isEmpty()) return new Availability(false, null, false); // Never echo malformed input.
        String label = key.orElseThrow(); // The guard above established that a key exists.
        return new Availability(true, label, names.available(label)); // Take a single point-in-time reading.
    }
}
