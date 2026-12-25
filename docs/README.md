# madethis documentation

**Phase 6 in progress.** Next is 6.10. See the [webmail lessons](WEBMAIL.md) and [commands](BUILD.md#12-phase-6-webmail-lab). No live email integration.

## Where to look

| Question | Source |
| --- | --- |
| How do I build, test and read the code? | [PowerShell commands, local PostgreSQL and source walkthrough](BUILD.md) |
| What can users do and what must stay private? | [Product journeys and scope](PROJECT.md#12-user-journeys) |
| What is finished and what remains? | [Feature checklist](ROADMAP.md) and [work record](#work-record) |
| What technologies and data contracts do we use? | [Architecture](PROJECT.md#2-architecture), [database](PROJECT.md#8-data-model) and [HTTP API](PROJECT.md#9-api-contract) |
| Where do we change the logo, domain and appearance? | [Shared settings](../config/project.env), [configuration contract](PROJECT.md#24-one-source-of-truth) and [visual direction](PROJECT.md#6-frontend-design-and-navigation) |
| How do we verify a feature? | [C01–C20 acceptance criteria](PROJECT.md#12-acceptance-criteria) |
| How do we prepare a local installation? | [Local setup](OPERATIONS.md#2-local-environment-and-configuration), [public defaults](../config/project.env), [runtime example](../.env.example) and [local test credentials](../.env.secrets.example) |
| How do we operate and recover the service? | [Provider setup](OPERATIONS.md#3-production-provisioning), [deployment](OPERATIONS.md#4-build-cicd-and-deploy), [recovery](OPERATIONS.md#5-backups-recovery-and-maintenance) and [release gate](OPERATIONS.md#7-release-gate) |
| How do we collaborate and learn? | [Repository instructions](../AGENTS.md), [contributor guide](../README.md#contributing) and [license](../LICENSE) |

## Feature map

Follow the rows in order. The task IDs stay stable even when the sequence changes. CV editing and publishing are the last two feature phases. Each checkbox in the roadmap records completion.

| Phase | What we will demonstrate | Design |
| --- | --- | --- |
| [0 · Foundation](ROADMAP.md#phase-0-foundation) | Start locally and change the branding through configuration | [Stack and hosting](PROJECT.md#2-architecture) |
| [1 · Identity](ROADMAP.md#phase-1-identity) | Sign in, recover access and manage sessions | [Authentication](PROJECT.md#3-identity-authentication-and-privacy) |
| [2 · Handles](ROADMAP.md#phase-2-handles-and-hosted-routing) | Claim one name even under simultaneous requests | [Handle rules](PROJECT.md#41-handle-rules) |
| [5 · DNS](ROADMAP.md#phase-5-external-dns) | Connect an external site and switch back | [External mode](PROJECT.md#43-external-mode) |
| [6 · Webmail](ROADMAP.md#phase-6-webmail) | Receive, forward and reply from the owned alias | [Email](PROJECT.md#7-email) |
| [7 · MCP](ROADMAP.md#phase-7-authenticated-mcp) | Authorize a client, claim a handle and confirm a DNS request | [MCP server](PROJECT.md#10-mcp-server) |
| [8.1–8.5 · Operations](ROADMAP.md#phase-8-operational-preparation) | Moderate abuse, export an account and restore a backup | [Operational requirements](PROJECT.md#11-capacity-privacy-moderation-and-observability) |
| [3 · CV editor](ROADMAP.md#phase-3-private-cv-editor) | Edit privately, connect CV tools, switch themes and print a PDF | [CV model and form](PROJECT.md#5-cv-data-form-and-public-rendering) |
| [4 · Publishing](ROADMAP.md#phase-4-publishing) | Publish selected fields and withdraw the public copy | [Public page](PROJECT.md#54-pdf-and-hosted-personal-page) |
| [8.6–8.13 · Release checks](ROADMAP.md#release-verification) | Run the full suite, verify live services and rehearse recovery | [Release gate](OPERATIONS.md#7-release-gate) |

## Work record

Update the opening status when work changes hands. Record a short row per meaningful result. Include the item ID, date, changed area, command or test reference, observed outcome, skipped checks and next dependency. Record owner reviews here before advancing to another phase. Keep test data synthetic and omit machine paths, secrets, private content and account identifiers.

| Date | Item | Result and evidence | Remaining work |
| --- | --- | --- | --- |
| 2026-12-25 | Planning | Mapped C01–C20 to 73 tasks and moved the CV editor and publishing to the end of feature development. Documented the five design references and central branding settings. | Verify the complete installation at the final release gate. |
| 2026-12-25 | 0.1 | Verified Git 2.47.0, Java and javac 21.0.13.1, Maven 3.9.15, Node 24.24.0 and npm 11.21.3. Selected compatible stable releases per the [stack](PROJECT.md#21-stack). | Portable tools leave the machine defaults unchanged. |
| 2026-12-25 | 0.2 | Created the local baseline and `feature/foundation`. Confirmed Git ignores both runtime files and `.local/`. Recreated settings in a clean [local clone](OPERATIONS.md#25-local-git-walkthrough). | No remote configured or changes published. |
| 2026-12-25 | 0.3–0.5 | Maven `verify` passed 7 tests against native PostgreSQL 18.7. Verified the test-only MCP router, anonymous denial, strict public DTO, hosts, appearance and assets. Flyway applied V1 once, then found no pending migration. Readiness returned 503 during an outage and 200 after recovery. Three Node configuration tests passed. | Windows sandbox shutdown stalled on the disposable database. Immediate shutdown and recovery succeeded. Repeat with Testcontainers. |
| 2026-12-25 | 0.5 | Validated the local configuration response against the [OpenAPI schema](openapi.json). An extra field and an unknown display mode failed validation. The image URL returned 404 with the text logo selected. | Extend the contract as each endpoint ships. |
| 2026-12-25 | 0.6 | Angular lint, formatting, two unit tests and production build passed. Two Playwright cases passed in Edge. Tests caught and verified fixes for native form submission and collapsed SVG sizing on mobile. Inspected desktop and mobile screenshots. | The owner approved using the brand name until the logo arrives. |
| 2026-12-25 | 0.7–0.8 | Validated Compose configuration. Ran the built app through native Nginx with loopback paths and upstream. Verified unknown host 421, private health 404, configuration 200 and two passing browser tests. Verified a second real installation with changed domain, brand, image, display modes and attribution. Restored the original identity. | Verify container networking, health probes and automatic template substitution. |
| 2026-12-25 | 0.9 | The clean local clone passed Node tests, Maven verification, locked npm installation, formatting, ESLint, Vitest, Angular build and browser tests through the native proxy. Added [the workflow](../.github/workflows/ci.yml). | The first hosted result is recorded below. |
| 2026-12-25 | Phase 0 review | Owner requested the next step after the local demonstration. Opened `feature/identity` from `feature/foundation`. | Carry the container checks forward. |
| 2026-12-25 | 1.1 | [Maven verification](OPERATIONS.md#26-reproduce-the-account-storage-checks) passed 16 tests with zero skips, including 9 new [identity tests](../backend/src/test/java/org/madethis/platform/auth/IdentityStorageTest.java). Concurrent inserts for one verified address and one provider subject each had one winner. One token use succeeded under contention. Tested expiry, purpose, replay, rollback, roles, suspension and cascading removal. | Production privilege separation remains open. The later GitHub run verified Testcontainers. |
| 2026-12-25 | 1.1 | Upgraded local development and test databases from V1 to V2. The packaged app applied both migrations on an empty PostgreSQL 18 database and none on restart. Checked that the four identity tables were empty after cleanup. Readiness was UP. Three Node, two Angular and two Edge browser tests passed. | Public account routes were still pending at this checkpoint. |
| 2026-12-25 | 1.2 | [Browser session rules](PROJECT.md#33-browser-boundary-implemented-in-12) verified by 22 Maven tests with zero skips, including six new [session tests](../backend/src/test/java/org/madethis/platform/config/BrowserSessionTest.java). Checked exact origin, session invalidation, expiry, denial and throttling against the native setup. | Verify rotation during real sign-in in 1.5 and cookie delivery over deployed HTTPS before release. |
| 2026-12-25 | 1.2 | Three launcher tests, Compose model validation, formatting, lint, two Angular tests and production build passed. All three Edge tests passed twice, through the Angular proxy and native Nginx. Unknown host returned 421. Private health returned 404 at the gateway. | The later hosted job repeated these checks in Compose. |
| 2026-12-25 | Teaching | Added [the build guide](BUILD.md) and beginner notes to handwritten source and tests. Moved explanations outside Java text blocks and the CSS gradient after compilation and SQL checks caught misplaced notes. Added a browser regression check for both gradient layers. | Keep examples, commands and the response format current. |
| 2026-12-25 | 1.3 | [Mail and database tests](BUILD.md#account-mail-checks) passed in Maven verification with 36 tests, zero skips. V3 applied to both native databases. Eight mail integration tests exercised the final-slot race, independent database lock, rollback, cooldowns, expiry of attempt history, private preview and safe logs. Five transport tests covered capture limits and simulated provider replies. | Connect signup and confirmation in 1.4, then login and recovery in 1.5. |
| 2026-12-25 | 1.3 | Three launcher, two Angular and three Edge tests passed. The restarted backend returned readiness `UP`, preview `200` for a direct local tool, and `403` for missing intent and browser origin. | No live mail, cloud account or deployment used. Verify real sender and OAuth callbacks in 8.8. |
| 2026-12-25 | 1.4 | 38 backend and four browser tests passed. Lint and Angular production build passed. Confirmed pending, expired, single-use and Argon2id behavior with local PostgreSQL. | Next is 1.5 for sign-in and recovery. |
| 2026-12-25 | 1.5 | 40 backend tests and four browser tests passed, including login rotation, reset, grant revocation, denied unverified access and logout. Lint and Angular production build passed. | Next is 1.6 for simulated GitHub sign-in. |
| 2026-12-25 | 1.6 | 42 backend tests and five Edge tests passed, plus lint and build. Checked private and missing email, cancellation, replay, provider outage and collision. | Next is 1.7 for simulated Google sign-in. |
| 2026-12-25 | 1.7 | 44 backend and six browser tests passed plus lint. Verified the signed local token, rejected mismatched browser, nonce, audience, expiry, unverified email, malformed token and outage. | Next is 1.8 for account settings. |
| 2026-12-25 | 1.8 | 50 backend, three Angular and six native Edge tests passed. All five migrations validated. Resend retired older proofs on confirmation. Format, lint and production build passed. Two-browser link, unlink, revoke and mobile checks passed. Temporary Nginx served deep links, denied anonymous settings and hid the local inbox. Three gateway tests passed and three native-only cases were skipped. | Phase 1 is ready for owner review. Phase 2.1 awaits approval. |
| 2026-12-25 | Phase 1 review | Owner requested Phase 2. Created `feature/handles` from local `main`. | Live provider checks remain open. |
| 2026-12-25 | 2.1 | Four HandlePolicyTest cases passed, covering boundaries, padding, case, Unicode and every required reservation. No database required. | Next is 2.2, public search. |
| 2026-12-25 | 2.2 | 56 backend tests passed with V6. Lint, three Angular tests, the production build and two focused Edge tests passed. The Windows sandbox denied esbuild child processes, so the browser and build ran with process permissions. | Next is 2.3, transactional ownership. |
| 2026-12-25 | 2.3 | 59 backend checks passed with V7. Four focused ClaimTest cases passed after adding the two-tab race. Fifty verified MockMvc requests against PostgreSQL produced one 201, 49 conflicts and one row. One account racing for two names won once. | Next is 2.4, the owner dashboard. |
| 2026-12-25 | 2.4 | 61 backend checks passed including owner isolation. Format, lint, three Angular tests and production build passed. Two independent Edge contexts verified signup, prefill, 201/409, persistence after reload and mobile fit. | Next is 2.5, local hosted routing. |
| 2026-12-25 | 2.5 | 62 backend tests passed. Native Nginx validation, lint and the Edge race with gateway checks passed. Verified unpublished 200 without a cookie, unknown and dashboard 404, nested 421 and spoofed forwarded host 403. No external DNS or TLS used. | Next is 2.6, confirmed release and holds. |
| 2026-12-25 | 2.6 | 64 backend tests passed with V1–V8, including confirmation, expiry, replay, cleanup, permanent reservation and separate deadlines. Three launcher, three Angular, six native Edge and three gateway tests passed. Three native-only tests skipped behind Nginx. The two-browser exercise verified actual release, withdrawal and the name hold. Format, lint and production build passed. | Pause for owner review before Phase 5.1, external DNS validation. |
| 2026-12-25 | 0.4, 0.7, 0.9 | [The first job](https://github.com/IttehadT/madethis/actions/runs/51788479975/job/160104058598) stopped in the Docker build. Installing `unzip` in the builder preserved Maven's ZIP checksum. [The run on main at 4ab8f58](https://github.com/IttehadT/madethis/actions/runs/51791513475/job/160113731770) passed Spring with PostgreSQL Testcontainers, Angular, Compose startup, Playwright through Nginx, unknown host 421, private health 404 and cleanup. | Hosted checks cover Phase 1. Phase 2 remains local. See the [build guide](BUILD.md#checking-the-github-run). |
| 2026-12-25 | 5.1 | [Validate destinations](DNS.md#51-validate-destinations). Four policy tests passed for valid records, protected names, special addresses and invalid combinations. | Next is 5.2. |
| 2026-12-25 | 5.2 | [Confirm and reserve](DNS.md#52-confirm-and-reserve). Eleven checks passed including V9, CSRF, ownership, replay and simultaneous last-slot requests. | Next is 5.3. |
| 2026-12-25 | 5.3 | [Recover interrupted jobs](DNS.md#53-recover-interrupted-jobs). Ten DNS checks passed, including two workers, expired lease recovery, stale completion and five bounded attempts. | Next is 5.4. |
| 2026-12-25 | 5.4 | [Reconcile provider records](DNS.md#54-reconcile-provider-records). Nineteen checks passed including lost responses, partial success, replacement, duplicates, unmanaged records, mocked Cloudflare HTTP and V10. No live zone access. | Next is 5.5. |
| 2026-12-25 | 5.5 | [Review changes in the dashboard](DNS.md#55-review-changes-in-the-dashboard). All 80 backend and 3 Angular tests passed. Formatting, lint and production build passed. The two-browser lab exercised invalid input, preview, acceptance, verified records, reload and hosted return. | Next is 5.6. |
| 2026-12-25 | 5.6 | [Withdraw and protect a name](DNS.md#56-withdraw-and-protect-a-name). 85 backend tests passed with 11 migrations. Three launcher and three Angular tests, lint, formatting, production build, six native browser tests and three gateway regressions passed. Three native-only tests were skipped at the gateway. The separate two-browser Nginx lab passed, including all three record slots, mobile layout, hosted return and external release. | Pause for owner review. |
| 2026-12-25 | 6.1 | [Own a private mailbox](WEBMAIL.md#61-own-a-private-mailbox). Six tests passed with V12, account isolation, redacted message formatting, UTF-8 limits, oldest-message pruning and independent account-mail usage. | Next is 6.2. |
| 2026-12-25 | 6.2 | [Verify forwarding](WEBMAIL.md#62-verify-forwarding). Seven checks passed including V13, refusal before verification, exhausted capacity, repeated activation, DNS independence and removal. Cloudflare stayed disconnected. | Next is 6.3. |
| 2026-12-25 | 6.3 | [Authenticate the Worker](WEBMAIL.md#63-authenticate-the-worker). Eight Spring and two Worker checks passed including denial of anonymous, browser, expired and mismatched events, as well as replay-safe storage. | Next is 6.4. |
| 2026-12-25 | 6.4 | [Parse bounded MIME](WEBMAIL.md#64-parse-bounded-mime). Ten focused backend checks passed, including HTML, attachments, UTF-8 and redelivery. | Next is 6.5. |
| 2026-12-25 | 6.5 | [Forward once per decision](WEBMAIL.md#65-forward-once-per-decision). Twelve backend and four Worker checks passed locally, including full storage, lost responses, refresh, deactivation and outages. | Next is 6.6. |
| 2026-12-25 | 6.6 | [Read private messages](WEBMAIL.md#66-read-private-messages). Thirteen focused Spring checks, lint and the 390 px Edge mailbox exercise passed. | Next is 6.7. |
| 2026-12-25 | 6.7 | [Review a recipient](WEBMAIL.md#67-review-a-recipient). Fourteen focused backend checks passed. Lint and Angular build passed after fixing the event name. | Next is 6.8. |
| 2026-12-25 | 6.8 | [Reserve a send](WEBMAIL.md#68-reserve-a-send). Sixteen focused backend checks, lint and build passed. Concurrent retries charged once. Consent, deletion, suppression and monthly limits were exercised. | Next is 6.9. |
| 2026-12-25 | 6.9 | [Reconcile relay outcomes](WEBMAIL.md#69-reconcile-relay-outcomes). Nineteen backend checks, lint and a mobile Edge reply through the local relay passed. Real SMTP and provider feedback remain unverified. | Next is 6.10. |

## Open issues and decisions

| Related item | What remains unresolved | How we will resolve it |
| --- | --- | --- |
| 0.4 | The outage and recovery exercise used native PostgreSQL. The GitHub job starts a healthy stack and tears it down. | Restart the [Compose database](OPERATIONS.md#23-local-compose) with its volume intact. Verify retained data and private readiness returning 503 during an outage and 200 after recovery. |
| 8.7 | [The public GitHub repository](https://github.com/IttehadT/madethis) has a passing workflow on `main`. | Verify repository protections and reporting settings before release. |
| 1.3, 8.8 | Delivery to a real inbox and production client addressing remain unverified. Short recipient and peer cooldowns reset with the Java process. | Keep live account mail disabled until [owner checks](OPERATIONS.md#33-login-and-account-mail-setup) confirm the domain, sender, restricted key, shared allowance and trusted gateway behavior. |
| 5.6, 6.10, 8.8 | DNS checks used a local provider and mocked Cloudflare responses. | Verify the [live canary](OPERATIONS.md#external-dns-operator-checks) with the owner in 8.8. Add permanent retirement after mailbox activation in 6.10. |
| 8.7–8.12 | External integrations and free allowances are unverified. | Use fakes for local development. Record controlled live checks separately. |

When an issue is resolved, move its outcome into the work record and remove its open entry. Keep product decisions in [PROJECT.md](PROJECT.md), setup changes in [OPERATIONS.md](OPERATIONS.md) and task status in [ROADMAP.md](ROADMAP.md). Update the relevant sections in place so future sessions can resume without a separate document for each conversation.
