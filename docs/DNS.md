# External DNS lab

Start with the [build guide](BUILD.md#11-phase-5-dns-lab). Local examples use synthetic data. No public records change.

## 5.1 Validate destinations

Read [DnsPolicy](../backend/src/main/java/org/madethis/platform/dns/DnsPolicy.java) and [its tests](../backend/src/test/java/org/madethis/platform/dns/DnsPolicyTest.java). A Java record groups named fields. The policy returns an immutable list so later code cannot add a hidden record. The owner of `alice` selects either a CNAME (one alias) or an A and/or AAAA (numeric destinations). The server derives `alice.profiles.test` from trusted values. An optional 64-character hexadecimal verification ID uses [the asuid child template](https://learn.microsoft.com/azure/app-service/app-service-web-tutorial-custom-domain). Apex verification is unsupported.

Only enter the destination your host supplies. ASCII names can include valid Punycode. Check [IPv4](https://www.iana.org/assignments/iana-ipv4-special-registry/) and [IPv6](https://www.iana.org/assignments/iana-ipv6-special-registry/) special ranges when maintaining the policy. A name can change after validation. We check its spelling and suffix without resolving it or fetching a URL. There is no guarantee about its future addresses or HTTPS.

**Check yourself.** Who chooses the owner label? Why can't an A and a CNAME share the same name? Does syntax prove ownership? The claim fixes the label, an alias replaces other data at that name, and the hosting service must still verify ownership.

**Evidence** — Four policy tests passed for valid records, protected names, special addresses and invalid combinations.
