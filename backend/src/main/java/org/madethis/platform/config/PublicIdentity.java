/*
 * This record is the public response shape of GET /api/v1/config.
 * Its components become JSON properties in the Angular PublicIdentity interface.
 * Only these public fields are available to the page. Database credentials stay elsewhere.
 * Installation calls validateDomain before creating this value.
 * The compact constructor also checks both names and the appearance modes.
 * For example, a local installation can use profiles.test while a production one cannot.
 * Throwing during startup prevents invalid settings from reaching a request.
 */
package org.madethis.platform.config; // This namespace groups installation settings and their HTTP handlers.

import java.util.Locale; // Locale.ROOT makes case conversion independent of the computer language.
import java.util.Set; // A collection of distinct allowed values.
import java.util.regex.Pattern; // A compiled regular expression used repeatedly.

/**
 * Immutable public API fields. Construct these from the selected environment once
 * at startup. A request Host header can never change our domain or source links.
 */
public record PublicIdentity( // A public record declares its data in parentheses and provides read accessors.
        String baseDomain, // Effective host without the scheme or port.
        String brandName, // Text shown in the title and the logo fallback.
        String logoUrl, // Relative asset path, or null when branding is text.
        String colorMode, // Light, dark or the browser's preferred appearance.
        String glassMode, // The solid option disables translucent panels.
        String authorName, // Visible author credit.
        String authorUrl, // The profile link derived at startup.
        String repositoryUrl) { // Final component. The brace opens the record body.

    // private limits visibility. static final compiles the 1–63 character DNS rule once.
    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");

    /** Only canonical DNS names can be used as the origin shared by Nginx and the app. */
    // void means success returns no data. Invalid input throws an exception.
    static void validateDomain(String domain, boolean local) {
        // Check the total length, multiple labels and lowercase spelling.
        if (domain.length() > 253 || !domain.contains(".") || !domain.equals(domain.toLowerCase(Locale.ROOT))
                // != means different. Local mode and the .test ending must agree.
                || domain.endsWith(".test") != local || !domain.matches(".*\\.[a-z]{2,63}")) {
            // Stop startup before constructing links from this host.
            throw new IllegalArgumentException("Invalid BASE_DOMAIN for this environment");
        }
        // A for-each loop checks every part. Negative split limit retains empty labels.
        for (String label : domain.split("\\.", -1)) {
            if (!LABEL.matcher(label).matches()) { // A whole label must match, including its first and last characters.
                // Reject an empty label or illegal character without echoing the input.
                throw new IllegalArgumentException("Invalid domain label");
            }
        }
    }

    /** Fail early on invalid appearance settings, control characters and unusable names. */
    public PublicIdentity { // This compact constructor runs before Java assigns the record fields.
        // Set.of creates an immutable set. !contains means a choice is unknown.
        if (!Set.of("light", "dark", "system").contains(colorMode)
                || !Set.of("auto", "solid").contains(glassMode)) { // Reject unknown glass settings independently of the chosen color.
            throw new IllegalArgumentException("Invalid appearance mode"); // An exception prevents creation of a partly valid record.
        }
        if (!validName(brandName) || !validName(authorName)) { // Reuse the same rule for the two displayed names.
            // Use a safe field description instead of logging a person's name.
            throw new IllegalArgumentException("Invalid display name");
        }
    }

    private static boolean validName(String name) { // private keeps this true-or-false helper within the record.
        // && requires all three checks. :: passes a method to test each code point.
        return !name.isBlank() && name.length() <= 100 && name.codePoints().noneMatch(Character::isISOControl);
    }
}
