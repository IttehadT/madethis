/*
 * These examples run with no Spring server and no provider credentials.
 * Start with a claim and two different installation domains.
 * A valid form gives exact owner names, never a wildcard or the platform root.
 * Every invalid case must fail before capacity or network work begins.
 * The loop keeps representative boundary cases beside their expected outcome.
 * No data leaves the test process.
 */
package org.madethis.platform.dns;

import static org.assertj.core.api.Assertions.*; // Compare values and expected failures.
import org.junit.jupiter.api.Test; // Each annotated method is one example.
import org.madethis.platform.dns.DnsPolicy.Target; // Same input as the owner form.

class DnsPolicyTest {
    @Test
    void derivesNamesAndCanonicalValues() {
        var site = new Target("PageS.GitHub.IO.", null, null, null); // DNS case and final dot are immaterial.
        assertThat(DnsPolicy.records("alice", "profiles.test", site)).containsExactly(
                new DnsPolicy.Entry("CNAME", "alice.profiles.test", "pages.github.io"));
        var dual = new Target(null, "8.8.8.8", "2606:4700:4700::1111", "A".repeat(64));
        var records = DnsPolicy.records("alice", "changed.test", dual); // Derive the child after a rebrand.
        assertThat(records).extracting(DnsPolicy.Entry::type).containsExactly("A", "AAAA", "TXT");
        assertThat(records.getLast().name()).isEqualTo("asuid.alice.changed.test");
        assertThat(records.get(1).value()).isEqualTo("2606:4700:4700:0:0:0:0:1111");
    }

    @Test
    void blocksNamesWithNoSafePublicDestination() {
        for (String bad : new String[]{"localhost", "user.local", "user.internal", "profiles.net",
                "a.PROFILES.net.", "*.net", "a..net", "a-.net", "xn--a.com", "https://a.co", "a.co:88",
                "a.co/", "bücher.org", "8.8.8.8", "127.0.0.1.nip.io", "x.onion", "foo.example.org"}) {
            reject(new Target(bad, null, null, null)); // Each bad input fails independently.
        }
    }

    @Test
    void refusesSpecialAndAmbiguousAddresses() {
        for (String bad : new String[]{"127.0.0.1","10.2.3.4","192.168.1.1","172.31.1.2","100.64.0.1",
                "169.254.169.254","192.0.2.1","198.18.0.1","224.1.1.1","255.255.255.255","8.08.8.8","256.1.1.1"}) {
            reject(new Target(null, bad, null, null));
        }
        for (String bad : new String[]{"::1","fe80::1%4","fc00::1","::ffff:127.0.0.1","2001:db8::1",
                "2002:7f00::","3fff::1","2600:::1","2001::1","ff00::1"}) {
            reject(new Target(null, null, bad, null)); // Block special IPv6 space as well.
        }
    }

    @Test
    void forbidsMixedRecordsAndArbitraryProofs() {
        reject(new Target(null, null, null, null)); // No destination.
        reject(new Target("pages.github.io", "8.8.8.8", null, null)); // Alias and address collide.
        reject(new Target("pages.github.io", null, null, "arbitrary TXT"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                DnsPolicy.records("admin", "profiles.net", new Target(null, "8.8.8.8", null, null)));
    }

    private void reject(Target target) {
        assertThatIllegalArgumentException().isThrownBy(() -> DnsPolicy.records("alice", "profiles.net", target));
    }
}
