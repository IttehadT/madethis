# External DNS lab

Start with the [build guide](BUILD.md#11-phase-5-dns-lab). Local examples use synthetic data. No public records change.

## 5.1 Validate destinations

Read [DnsPolicy](../backend/src/main/java/org/madethis/platform/dns/DnsPolicy.java) and [its tests](../backend/src/test/java/org/madethis/platform/dns/DnsPolicyTest.java). A Java record groups named fields. The policy returns an immutable list so later code cannot add a hidden record. The owner of `alice` selects either a CNAME (one alias) or an A and/or AAAA (numeric destinations). The server derives `alice.profiles.test` from trusted values. An optional 64-character hexadecimal verification ID uses [the asuid child template](https://learn.microsoft.com/azure/app-service/app-service-web-tutorial-custom-domain). Apex verification is unsupported.

Only enter the destination your host supplies. ASCII names can include valid Punycode. Check [IPv4](https://www.iana.org/assignments/iana-ipv4-special-registry/) and [IPv6](https://www.iana.org/assignments/iana-ipv6-special-registry/) special ranges when maintaining the policy. A name can change after validation. We check its spelling and suffix without resolving it or fetching a URL. There is no guarantee about its future addresses or HTTPS.

**Check yourself.** Who chooses the owner label? Why can't an A and a CNAME share the same name? Does syntax prove ownership? The claim fixes the label, an alias replaces other data at that name, and the hosting service must still verify ownership.

**Evidence** — Four policy tests passed for valid records, protected names, special addresses and invalid combinations.

## 5.2 Confirm and reserve

[DnsController](../backend/src/main/java/org/madethis/platform/dns/DnsController.java) keeps one preview in the server session. [DnsService](../backend/src/main/java/org/madethis/platform/dns/DnsService.java) checks its ID, deadline, account, grant and revision. A revision is a version number. If another tab already changed version 1 to 2, a second confirmation of version 1 fails.

[DnsStore](../backend/src/main/java/org/madethis/platform/dns/DnsStore.java) locks the handle and the shared inventory row. With one slot left, Alice commits first. Bob wakes up, reads the new sum and gets DNS_CAPACITY. His hosted page stays available. The integration test also caught a Java detail. Spring can put a proxy around a repository. Calling its methods reaches the initialized object. Reading fields directly on that proxy can see default values.

**Check yourself.** Does preview reserve anything? Why store the choice on the server? What does HTTP 202 mean? Preview reserves nothing, the server retains the reviewed input, and 202 confirms only the durable queue entry.

**Evidence** — Eleven checks passed including V9, CSRF, ownership, replay and simultaneous last-slot requests.
