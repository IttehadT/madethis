# Local acceptance and launch status

**26 December 2026.** Phases 1–7 are implemented. [GitHub Actions](https://github.com/IttehadT/madethis/actions/runs/51942647025) verified the four-container stack on Ubuntu, including loss and recovery of PostgreSQL. The full native exercise uses real PostgreSQL and local provider simulations. The public installation remains closed. [Reproduce the checks](BUILD.md#17-local-acceptance) · [Release gate](OPERATIONS.md#7-release-gate) · [Owner steps](ROADMAP.md#owner-setup-and-live-verification)

## What visitors see

The same fictional account appears in both screenshots. The editor includes a private contact address and headline. The public page shows the selected name, location, summary and experience. The form for reporting a website opens on the application host.

[![Private CV editor with a side-by-side draft and form](screenshots/editor.png)](screenshots/editor.png)

[![Approved CV at 390 pixels with a report link](screenshots/website-mobile.png)](screenshots/website-mobile.png)

## Checks against the specification

The [acceptance criteria](PROJECT.md) include both application behavior and real provider results. A local success in the middle column leaves the live work in the last column open.

| Criteria | Evidence on disposable accounts | Still to verify |
| --- | --- | --- |
| C01–C02 | 26 migrations, fresh schema and no-op repeat, Compose restart, separate runtime role, changed branding and domain, source links and appearance switches | Target VM and real certificates |
| C03–C04 | Browser email verification and reset, revoked sessions, simulated identity providers, signed-in account changes and rejection cases | GitHub, Google and account mail with controlled live accounts |
| C05–C06 | Concurrent claims, wildcard gateway, private host isolation, unknown and nested hosts, neutral unpublished root | Authoritative apex, wildcard and proxy routing |
| C07–C09 | Four themes, mobile editor, autosave and recovery, snapshots, portrait checks, five generated PDFs, two-tab conflict handling and concurrent browser/MCP saves | Final owner review of the interface |
| C10 | Simulated record changes, timeout handling, quota, release and withdrawal on return to hosted mode | Controlled provider record and cleanup |
| C11–C12 | Inbox, forwarding, Worker retries, duplicate protection, account-mail budgets and retirement in local tests | Actual incoming delivery, verified forwarding and suppression |
| C13–C15 | Inspector, browser consent, scoped calls, revocation, origin and CSRF checks, unsafe links, uploads and escaped SSR output | Approved target client and production cookie/proxy behavior |
| C16 | Guest reporting, deduplication, admin moderation, export, deletion, three isolated encrypted restores including an older public snapshot | Live policy review and trusted ledger reconciliation |
| C17–C18 | Capacity guards, four ARM64 archives, private media permissions, closed upgrade, failed migration and rollback rehearsal | Free-tier eligibility, ARM64 execution, load and clean-host recovery measurements |
| C19 | Keyboard navigation, mobile layout, reduced motion, solid surfaces and light/dark/system checks. Text on canvas measured at least 6.44 to 1 for the two shared foreground tokens. Public body text measured 16px at four widths. | Owner review and testing on actual devices. This sample is not an accessibility certification. |
| C20 | Local one-to-one mail, sender ownership, quota, retries, uncertain outcomes and suppression checks | Approved relay for user correspondence, consented delivery and sender authentication |

## Results and lessons

- Maven verified 144 tests with PostgreSQL 18. Node ran 7 tests. Angular ran 3 unit tests, lint, formatting and the browser and renderer builds.
- Edge passed 6 native cases and 3 gateway cases. The gateway skips the 3 identity cases requiring the private development inbox. Separate labs passed for handles and DNS, mail, Inspector, CV editing and PDF, publication and reporting, and account safety.
- A first identity rerun timed out waiting for a reset after repeated signups on one loopback peer. A fresh local preview passed all six. Keep test batches separate. The hourly cooldown resets with the process, while the shared budget stays in PostgreSQL.
- [The concurrency test](../backend/src/test/java/org/madethis/platform/mcp/McpTest.java) releases three writers together. Each submits revision zero. The winner saves revision one. The others must see a conflict and fetch the current draft before choosing a merge. The test checks the stored headline against the actual winner.
- Reviewed runtime license metadata for 112 Java archives using local Maven descriptors and the embedded Spring Boot tools license. Keep third-party terms and notices with any distributed binaries. Frontend runtime metadata includes MIT, Apache-2.0 and 0BSD. The npm production audit reported zero known vulnerabilities at review time. This check excludes development tools, JVM and OS advisory coverage.
- Checked tracked secret file patterns and selected key formats. Only the intended configuration templates and public defaults were tracked. No provider credentials were used for application testing. [Contribution guide](../CONTRIBUTING.md) · [Security contact procedure](../SECURITY.md)

## Owner checkpoint

Start with [hosting preparation](OPERATIONS.md#hosting-decision-for-this-installation). Keep the Ola.cv registration. Confirm eligible Oracle capacity and off-host backups before changing nameservers. Verify branch protection and a working private security contact. Keep provider integrations closed until the matching checks pass. The [remaining milestones](ROADMAP.md#owner-setup-and-live-verification) end with explicit owner approval.
