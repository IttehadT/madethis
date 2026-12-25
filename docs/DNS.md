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

## 5.3 Recover interrupted jobs

[DnsQueue](../backend/src/main/java/org/madethis/platform/dns/DnsQueue.java) uses `FOR UPDATE SKIP LOCKED`. Two workers can ask for the next row together. One wins the row, commits a random two-minute lease and releases the database lock. The other skips the row. A restart can reclaim an expired lease by replacing the token. Every write checks both the revision (owner choice) and lease (worker attempt).

**Check yourself.** What if a worker crashes? What if an owner changes their mind? What if a provider requests a longer wait? Expired leases are recoverable, superseded results cannot overwrite newer choices, and the larger retry delay wins. Five failed attempts stop automatic retries.

**Evidence** — Ten DNS checks passed, including two workers, expired lease recovery, stale completion and five bounded attempts.

## 5.4 Reconcile provider records

The [worker](../backend/src/main/java/org/madethis/platform/dns/DnsWorker.java) lists the provider's records before each attempt. Imagine a provider saves an A record but the reply is lost. The next worker checks its marker, owner, type and value. It keeps the existing ID, creates only missing records and verifies the entire set. A conflicting marker, unexpected owner or duplicate stops the change. The scheduled worker shares these rules with the test harness.

**Check yourself.** What survives a restart? Why read twice? What does a conflict do? PostgreSQL retains both job and simulated remote data. The first read prevents duplicate mutations, the second verifies results, and conflicting records require review. See [operator checks](OPERATIONS.md#external-dns-operator-checks) for real setup later.

**Evidence** — Nineteen checks passed including lost responses, partial success, replacement, duplicates, unmanaged records, mocked Cloudflare HTTP and V10. No live zone access.

## 5.5 Review changes in the dashboard

Open [account settings](http://127.0.0.1:4200/account/settings) with a local test claim. Choose **Connect external host**. Try `localhost`, then replace it with `pages.github.io` in the simulation. Review the exact name, destination and HTTPS responsibility. Confirm once. The [Angular panel](../frontend/src/app/features/account/domain-settings.ts) polls the owner API six times at most. The preview never includes a provider token. The form sends only the preview ID and confirmation on the final PUT.

**Check yourself.** What is pending? Does provider acceptance prove HTTPS works? What does retry do? Pending means the provider work is queued or incomplete. A repeat read confirms records while public DNS caches and the host certificate remain independent. A manual retry creates a fresh reviewed revision.

**Evidence** — All 80 backend and 3 Angular tests passed. Formatting, lint and production build passed. The two-browser lab exercised invalid input, preview, acceptance, verified records, reload and hosted return.

## 5.6 Withdraw and protect a name

**Return to hosted.** [The claim lookup](../backend/src/main/java/org/madethis/platform/claim/ClaimRepository.java) checks both modes and the absence of a job. A provider can create a record even if the reply never reaches us. Switching back must remove that record and verify absence before the neutral page returns. No public snapshot appears.

**Release.** [The service](../backend/src/main/java/org/madethis/platform/dns/DnsService.java) requires the exact handle, confirmation and a recent identity check. A purely hosted name can go straight to a hold. For a name with pending or applied records, the service responds with 202 and keeps it in CLEANUP. The worker rechecks the provider, deletes only managed records and confirms absence. The same transaction then detaches the owner and starts both 720-hour deadlines. If cleanup fails, repair the underlying issue and repeat the identity check and confirmation. The browser never retries the destructive action on its own.

**Suspension.** An administrator confirms a reason through the protected API. A [minimal audit record](../backend/src/main/resources/db/migration/V11__handle_suspension_log.sql) captures the actor, claim, reason and time. Cleanup leaves the name suspended. Admin setup and controlled restoration belong to Phase 8.1. Mailbox behavior and CV drafts require Phases 6 and 4.

**Check yourself.** Why do two hosted flags sometimes fail to prove safety? When does the hold start? Can a suspended name be claimed again? An unresolved job may have changed DNS, a hold starts only after cleanup, and suspension keeps the existing owner attached.

**Evidence** — 85 backend tests passed with 11 migrations. Three launcher and three Angular tests, lint, formatting, production build, six native browser tests and three gateway regressions passed. Three native-only tests were skipped at the gateway. The separate two-browser Nginx lab passed, including all three record slots, mobile layout, hosted return and external release.
