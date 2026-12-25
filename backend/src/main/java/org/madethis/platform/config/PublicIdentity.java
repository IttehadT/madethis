package org.madethis.platform.config;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable public API fields. Construct these from the selected environment once
 * at startup. A request Host header can never change our domain or source links.
 */
public record PublicIdentity(
        String baseDomain,
        String brandName,
        String logoUrl,
        String colorMode,
        String glassMode,
        String authorName,
        String authorUrl,
        String repositoryUrl) {

    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");

    /** Only canonical DNS names can be used as the origin shared by Nginx and the app. */
    static void validateDomain(String domain, boolean local) {
        if (domain.length() > 253 || !domain.contains(".") || !domain.equals(domain.toLowerCase(Locale.ROOT))
                || domain.endsWith(".test") != local || !domain.matches(".*\\.[a-z]{2,63}")) {
            throw new IllegalArgumentException("Invalid BASE_DOMAIN for this environment");
        }
        for (String label : domain.split("\\.", -1)) {
            if (!LABEL.matcher(label).matches()) {
                throw new IllegalArgumentException("Invalid domain label");
            }
        }
    }

    /** Fail early on invalid appearance settings, control characters and unusable names. */
    public PublicIdentity {
        if (!Set.of("light", "dark", "system").contains(colorMode)
                || !Set.of("auto", "solid").contains(glassMode)) {
            throw new IllegalArgumentException("Invalid appearance mode");
        }
        if (!validName(brandName) || !validName(authorName)) {
            throw new IllegalArgumentException("Invalid display name");
        }
    }

    private static boolean validName(String name) {
        return !name.isBlank() && name.length() <= 100 && name.codePoints().noneMatch(Character::isISOControl);
    }
}
