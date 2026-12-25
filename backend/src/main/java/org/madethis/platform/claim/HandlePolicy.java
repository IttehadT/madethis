/*
 * One handle can become a website label and a mailbox name.
 * Search, ownership and future alias creation need exactly the same spelling.
 * This class turns an untrusted suggestion into one canonical database key.
 * An empty result means the suggestion cannot be offered to anyone.
 * Valid syntax alone says nothing about who owns a name.
 * Only a committed database write can decide that question.
 * No network, clock, session or database is needed to run this rule.
 */
package org.madethis.platform.claim; // Keep the rule beside the feature that owns names.

import java.util.Locale; // Explicit casing rules avoid machine-dependent results.
import java.util.Optional; // A return value with either one string or no value.
import java.util.Set; // Membership tests ignore order and repeated lookups stay inexpensive.
import java.util.regex.Pattern; // Compile the character rules once for all callers.

/** Shared spelling and reservation policy for one label, never an entire hostname. */
public final class HandlePolicy { // final prevents subclasses from changing the rule.
    private HandlePolicy() {} // Only static methods are needed, so nobody constructs this class.

    // One alphanumeric at each end plus 1–30 middle characters gives 3–32 total.
    // Check the original alphabet first. Some Unicode letters lowercase to ASCII.
    private static final Pattern LABEL = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9-]{1,30}[a-zA-Z0-9]");

    // Keep the complete system list together. Set.of creates an immutable set.
    // Even names already excluded by syntax stay protected if the syntax changes.
    private static final Set<String> RESERVED = Set.of(
            "www", "api", "app", "admin", "mcp", "mail", "smtp", "imap", "mx", "notify",
            "support", "abuse", "security", "postmaster", "hostmaster", "noreply", "docs",
            "status", "assets", "auth", "login", "billing", "root", "localhost", "autodiscover", "_domainkey");

    /**
     * Return the common key for search, claim and alias checks, or empty for an invalid input.
     * For example, " Samira-01 " produces "samira-01". No user input is logged or persisted.
     */
    public static Optional<String> normalize(String input) {
        // A modest raw limit bounds processing even if most of the input is padding.
        if (input == null || input.length() > 128) return Optional.empty();
        String label = input.strip(); // Remove whitespace around the suggestion, keeping interior spaces invalid.
        if (!LABEL.matcher(label).matches()) return Optional.empty(); // The entire label must match.

        String key = label.toLowerCase(Locale.ROOT); // ROOT makes ASCII I become i on every machine.
        if (key.startsWith("xn--") || RESERVED.contains(key)) return Optional.empty(); // Protect IDN and system names.
        return Optional.of(key); // Wrap the accepted key so callers must account for absence.
    }
}
