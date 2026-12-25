/*
 * Turn a signed-in owner's choices into at most three exact DNS records.
 * A CNAME names another host. A and AAAA carry IPv4 and IPv6 literals.
 * TXT here can prove control of one subdomain using a supported template.
 * Only the database claim and the installation supply the owner name.
 * Validate locally without sending requests to a submitted destination.
 * Checking syntax cannot tell us whether a remote site works or owns a certificate.
 * Preview and commit both call this policy so they cannot disagree about scope.
 */
package org.madethis.platform.dns; // Keep DNS rules independent of controllers.

import java.net.IDN; // Validate ASCII labels and internationalized encodings.
import java.net.InetAddress; // Canonical representation after literal-only checks.
import java.net.UnknownHostException; // Invalid numeric address.
import java.util.*; // Immutable record lists and locale-independent case folding.
import org.madethis.platform.claim.HandlePolicy; // Reuse the reserved name rules.
import org.springframework.security.web.util.matcher.IpAddressMatcher; // Standard network prefix comparison.

final class DnsPolicy {
    private DnsPolicy() {} // Static rules need no database or network client.

    /** Only destination values cross the input boundary. Null means absent. */
    record Target(String cname, String ipv4, String ipv6, String verification) {
        @com.fasterxml.jackson.annotation.JsonAnySetter // Reject attempts to add owner labels or record types.
        public void unexpected(String key, Object value) { throw invalid(); }
    }

    /** A resolved display name is derived again whenever the installation changes. */
    record Entry(String type, String name, String value) {}

    // Keep the allowed template in one place, including the cleanup path.
    static String name(String owner, String type) {
        return "TXT".equals(type) ? "asuid." + owner : owner;
    }

    static List<Entry> records(String handle, String domain, Target target) {
        if (handle == null || HandlePolicy.normalize(handle).filter(handle::equals).isEmpty() || target == null) throw invalid();
        String owner = handle + "." + domain; // Never accept a caller's zone or relative name.
        boolean addresses = target.ipv4() != null || target.ipv6() != null;
        if ((target.cname() != null) == addresses || owner.length() > 253) throw invalid(); // Exactly one route.
        var result = new ArrayList<Entry>(3); // One slot per selected type.
        if (target.cname() != null) result.add(new Entry("CNAME", owner, host(target.cname(), domain)));
        if (target.ipv4() != null) result.add(new Entry("A", owner, address(target.ipv4(), false)));
        if (target.ipv6() != null) result.add(new Entry("AAAA", owner, address(target.ipv6(), true)));
        if (target.verification() != null) {
            String child = name(owner, "TXT"); // The separate child also avoids a CNAME collision.
            if (child.length() > 253 || !target.verification().matches("[A-Fa-f0-9]{64}")) throw invalid();
            result.add(new Entry("TXT", child, target.verification())); // Preserve the exact case of the proof.
        }
        return List.copyOf(result); // Freeze the result before displaying it.
    }

    private static final Set<String> INTERNAL = Set.of("local", "localhost", "lan", "internal", "corp", "home",
            "private", "localdomain", "arpa", "onion", "alt", "invalid", "example", "test", "example.com",
            "example.net", "example.org", "intranet", "svc", "cluster", "nip.io", "sslip.io", "localtest.me");

    private static String host(String raw, String domain) {
        if (raw.length() > 254 || !raw.matches("[A-Za-z0-9.-]+")) throw invalid(); // No scheme, credentials or port.
        String ascii = raw.toLowerCase(Locale.ROOT).replaceFirst("\\.$", ""); // Strip one DNS root dot.
        if (ascii.length() > 253 || !ascii.matches(".+\\.(?:[a-z]{2,63}|xn--[a-z0-9-]{2,59})")) throw invalid();
        if (under(ascii, domain) || INTERNAL.stream().anyMatch(zone -> under(ascii, zone))) throw invalid();
        for (String label : ascii.split("\\.", -1)) { // Keep empty labels so consecutive dots fail.
            if (label.isEmpty() || !IDN.toASCII(label, IDN.USE_STD3_ASCII_RULES).equals(label)) throw invalid();
            if (label.startsWith("xn--")) {
                String decoded = IDN.toUnicode(label); // Malformed Punycode can come back unchanged.
                if (decoded.equals(label) || !IDN.toASCII(decoded, IDN.USE_STD3_ASCII_RULES).equals(label)) throw invalid();
            }
        }
        return ascii;
    }

    private static boolean under(String name, String zone) {
        return name.equals(zone) || name.endsWith("." + zone); // Compare whole DNS labels.
    }

    // Exclude special-purpose ranges, including documentation, translation and transition networks.
    private static final List<IpAddressMatcher> BLOCKED = List.of("0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10",
            "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.0.0.0/24", "192.0.2.0/24",
            "192.31.196.0/24", "192.52.193.0/24", "192.88.99.0/24", "192.168.0.0/16", "192.175.48.0/24",
            "198.18.0.0/15", "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/3", "2001::/23",
            "2001:db8::/32", "2002::/16", "2620:4f:8000::/48", "3fff::/20")
            .stream().map(IpAddressMatcher::new).toList(); // Build matchers once for the whole process.

    static String address(String raw, boolean v6) {
        if (v6) {
            // A colon forces the JDK literal parser. Restrict IPv6 to global unicast 2000::/3.
            if (raw.length() > 39 || !raw.matches("[23][a-fA-F0-9]{3}:[a-fA-F0-9:]+")) throw invalid();
        } else {
            if (!raw.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) throw invalid(); // Four decimal octets only.
            for (String octet : raw.split("\\.")) {
                if (Integer.parseInt(octet) > 255 || octet.length() > 1 && octet.startsWith("0")) throw invalid();
            }
        }
        try {
            String value = InetAddress.getByName(raw).getHostAddress(); // Only literals reach this line.
            if (BLOCKED.stream().anyMatch(network -> network.matches(value))) throw invalid();
            return value; // Equivalent IPv6 spellings compare equal on provider readback.
        } catch (UnknownHostException malformed) {
            throw invalid(); // Do not reflect submitted data into an error.
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid DNS record");
    }
}
