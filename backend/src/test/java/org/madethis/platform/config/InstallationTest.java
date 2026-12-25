/*
 * These small tests exercise installation validation without a running database.
 * JUnit calls each method marked @Test independently.
 * The domain test distinguishes local addresses from production ones.
 * A temporary directory holds the one synthetic logo used by the file test.
 * MockEnvironment supplies key-value pairs without touching your real settings.
 * The last case constructs a record with a deliberately invalid theme.
 * An expected exception counts as success only if the exception type matches.
 */
package org.madethis.platform.config; // Tests in the same package can call the small configuration factories.

import static org.assertj.core.api.Assertions.*; // A static import makes assertion methods available without a class prefix.

import java.io.IOException; // File operations can report an input or output failure.
import java.nio.file.Files; // Writes the synthetic SVG fixture.
import java.nio.file.Path; // Represents a folder or a file.

import org.junit.jupiter.api.Test; // JUnit discovers annotated test methods.
import org.junit.jupiter.api.io.TempDir; // JUnit creates and cleans up a temporary folder.
import org.springframework.mock.env.MockEnvironment; // An in-memory settings source.

/** Fast configuration checks need neither a servlet container nor a database. */
class InstallationTest { // One class groups the installation checks.
    @Test // Run this method as one independent example.
    void productionAndTestDomainsCannotBeConfused() { // The descriptive name states the rule under test.
        PublicIdentity.validateDomain("example.org", false); // false selects production validation. A correct address should pass.
        // A for-each loop tries one bad address on every iteration.
        for (String invalid : new String[]{"example.org", "bad-.test", "https://site.test", "*.test", "x..test"}) {
            // The lambda defers validation until the assertion can observe the exception.
            assertThatThrownBy(() -> PublicIdentity.validateDomain(invalid, true))
                    .isInstanceOf(IllegalArgumentException.class); // Demand a configuration error for this invalid local example.
        }
        // Try the reverse mistake by passing a test address to production.
        assertThatThrownBy(() -> PublicIdentity.validateDomain("profiles.test", false))
                .isInstanceOf(IllegalArgumentException.class); // The same rule must protect production startup.
    }

    @Test // Start the file handling example.
    // @TempDir asks JUnit to supply an isolated directory argument.
    void onlyAReviewedLocalFilenameIsAllowed(@TempDir Path directory) throws IOException {
        // Point only this test's lookup at the temporary folder.
        var env = new MockEnvironment().withProperty("BRANDING_DIR", directory.toString());
        var installation = new Installation(); // Construct the factory directly without starting the application.
        // Try traversal, a URL, a missing asset and a script extension.
        for (String invalid : new String[]{"../icon.png", "https://e.test/icon.svg", "missing.svg", "icon.js"}) {
            env.setProperty("BRAND_LOGO", invalid); // Set just the filename for this iteration.
            // Any accepted entry would fail the test.
            assertThatThrownBy(() -> installation.logo(env)).isInstanceOf(IllegalArgumentException.class);
        }
        // Write a tiny valid asset to test the successful path.
        Files.writeString(directory.resolve("symbol.svg"), "<svg xmlns='http://www.w3.org/2000/svg'/>");
        env.setProperty("BRAND_LOGO", "symbol.svg"); // Select the approved filename.
        // Verify the type that the HTTP response would send.
        assertThat(installation.logo(env).contentType()).isEqualTo("image/svg+xml");
    }

    @Test // Start an appearance validation example.
    void rejectsUnknownAppearanceModes() { // This test checks the record constructor.
        // The fourth component deliberately supplies an unsupported mode.
        assertThatThrownBy(() -> new PublicIdentity("profiles.test", "Example", null, "invalid", "auto",
                // The remaining arguments complete the constructor call.
                "Maintainer", "https://example.org", "https://example.org/source"))
                .isInstanceOf(IllegalArgumentException.class); // Reject unknown modes before a page sees them.
    }
}
