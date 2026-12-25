/*
 * These examples run the same rule that will guard each handle entry point.
 * Arrange a suggested spelling, act by normalizing it and assert the result.
 * Both ends of the length range matter because the middle permits hyphens.
 * A second pass must produce the same key as the first pass.
 * Case variations must never turn a system name into a free handle.
 * The Kelvin sign is a useful test for accidental Unicode conversion.
 * These are JUnit unit tests, so Spring and PostgreSQL stay asleep.
 */
package org.madethis.platform.claim; // Share the source package with HandlePolicy.

import static org.assertj.core.api.Assertions.assertThat; // Start an assertion with the actual result.

import java.util.Locale; // Make uppercase test values independent of system settings.
import org.junit.jupiter.api.Test; // JUnit runs methods carrying this annotation.

class HandlePolicyTest {
    @Test // Prove that repeated validation cannot change the database key.
    void canonicalizesOnce() {
        var result = HandlePolicy.normalize(" \tIra-01 \n"); // var infers Optional<String>.
        assertThat(result).contains("ira-01"); // Inspect the string inside the optional.
        assertThat(HandlePolicy.normalize(result.orElseThrow())).isEqualTo(result); // A second pass agrees.
    }

    @Test // Include both legal boundaries, internal repeated hyphens and a numeric label.
    void acceptsTheInclusiveRange() {
        for (String label : new String[]{"1-2", "123", "a--b", "a".repeat(32)}) {
            assertThat(HandlePolicy.normalize(label)).contains(label); // Each lowercase input stays unchanged.
        }
    }

    @Test // Vary one error at a time, including untrusted null and excessive padding.
    void rejectsMalformedOrAmbiguousInput() {
        for (String bad : new String[]{null, "", "  ", "ab", "a".repeat(33), "-abc", "abc-", "a b",
                "a.b", "a_b", "a/b", "a@b", "xn--abc", "XN--ABC", "শহর", "Kay", "a\u0000b", " ".repeat(126) + "abc"}) {
            assertThat(HandlePolicy.normalize(bad)).as("input %s", bad).isEmpty(); // Identify any failing fixture.
        }
    }

    @Test // An independent list catches accidental deletion of a required reservation.
    void protectsSystemNamesInEveryCase() {
        for (String name : ("www api app admin mcp mail smtp imap mx notify support abuse security postmaster "
                + "hostmaster noreply docs status assets auth login billing root localhost autodiscover _domainkey").split(" ")) {
            assertThat(HandlePolicy.normalize(" " + name.toUpperCase(Locale.ROOT) + " ")).as(name).isEmpty();
        }
        assertThat(HandlePolicy.normalize("mail-box")).contains("mail-box"); // Only exact system names are reserved.
    }
}
