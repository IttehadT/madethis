# Implementation roadmap

Use this checklist for feature status. The [documentation index](README.md) holds the handoff, test evidence, blockers and owner reviews. Follow the [release plan](PROJECT.md#13-delivery-plan) in the order below. Original task numbers stay stable. The [acceptance criteria](PROJECT.md#12-acceptance-criteria) define the tests. Each numbered item is a unit we can explain, implement, demonstrate and review together.

**Build order** — 0 → 1 → 2 → 5 → 6 → 7 → 8.1–8.5 → 3 → 4. The CV editor and publishing are the last two feature phases. Only [release verification](#release-verification) follows them.

- An empty box means work remains. Record the current item or a specific blocker in the index. Check a box only when the stated result is demonstrated and the evidence is recorded.
- Work down each phase in order. Apply validation, ownership checks, input limits, accessible UI states, tests and documentation as each feature lands. Review with the owner before starting the next major phase.
- Run local provider simulations throughout. An integration can pass locally while its live check remains open under 8.7–8.13. Keep unverified live paths disabled. Only the owner configures external services and authorizes live tests.
- For a new feature, add an item under its phase, keep existing IDs stable and link its specification and test. If a regression invalidates a result, reopen the item and record the failed check.

## Phase 0. Foundation

**Goal** — From a clean checkout, one local command starts the stack. Changing the selected public settings updates the whole page. Covers C01, the foundation of C02 and the first C19 checks.

- [x] **0.1** Review the plan and verify Git, Java, the compiler, Node and npm in PowerShell. Check the [stack targets](PROJECT.md#21-stack) against official compatibility tables. Record stable releases and necessary changes. Check container availability here. The container-specific part of 0.4 requires Docker.
- [x] **0.2** Establish local Git history. Inspect existing metadata, initialize only if missing, review the file list for private settings, make a small baseline commit and practice switching to a feature branch. Verify that a fresh checkout can recreate the [local files](OPERATIONS.md#22-public-metadata-and-secret-configuration). Leave remote setup to the owner.
- [x] **0.3** Start `backend/` with Java 21, the Maven Wrapper, Spring MVC and a private health endpoint. Pin the compatible Boot and Spring AI versions. Test startup and a minimal protected MCP discovery path in isolation. Anonymous tool calls must fail. Keep the runtime integration disabled.
- [x] **0.4** Verify the container runtime and Compose, then bring up PostgreSQL 18 in `infra/compose.yml`. Add a reviewed Flyway migration and a Testcontainers test. A fresh database migrates once, restart preserves state and loss of connectivity fails readiness. [Passing hosted restart check](https://github.com/IttehadT/madethis/actions/runs/51942647025).
- [x] **0.5** Read one public identity from `config/project.env`. Resolve the local test domain once, validate logo and display modes and expose only safe public values at `GET /api/v1/config`. Reject conflicting settings, invalid hosts and unknown assets. Check logs and JSON for secrets.
- [x] **0.6** Initialize `frontend/` with Angular CLI, standalone components, strict TypeScript, shared SCSS tokens and locked dependencies. Follow the [visual direction](PROJECT.md#6-frontend-design-and-navigation). Test the logo and text fallback, bright and dark surfaces, reduced transparency, keyboard focus, loading and errors.
- [x] **0.7** Connect the browser, Nginx, Angular and Spring in Compose. Generate host rules from the same selected metadata, isolate the database and use explicit per-service settings. Prove the main host reaches the API, unknown hosts fail and a clean build starts with one command. [Container run](BUILD.md#checking-the-github-run).
- [x] **0.8** Exercise two installations with Playwright. Change the domain, brand, logo, appearance modes and attribution in one place. Verify the local host, title, links and light, dark and system modes without source edits. Check solid fallback and preserve LICENSE. Repeat for later features.
- [x] **0.9** Add formatting, linting, unit, integration, browser and container checks in `.github/workflows/ci.yml`. Run their local equivalents from a fresh checkout, verify failures stop the checks and document pinned versions and tested commands. [Failed and passing GitHub runs](BUILD.md#checking-the-github-run).

**Demo** — Start from empty local storage, show a healthy migrated database and the configured Angular page, restart, then demonstrate a second test domain. Review the browser → Nginx → Spring → PostgreSQL path.

## Phase 1. Identity

**Goal** — A person can register, verify, sign in, recover access and manage sessions privately. Covers C03, C04, C12 and C14.

- [x] **1.1** Introduce users, verified email uniqueness, provider identities, single-use tokens and controlled roles through migrations. Prove competing inserts cannot create duplicate verified identities. See [storage rules](PROJECT.md#81-account-storage) and [concurrency tests](../backend/src/test/java/org/madethis/platform/auth/IdentityStorageTest.java).
- [x] **1.2** Establish the Spring Security session, host-only cookies, exact origin and CSRF checks, allowed redirects, session expiry and rate limits. Test a legitimate browser request and a request from a sibling subdomain. See [the session policy](PROJECT.md#33-browser-boundary-implemented-in-12) and [the browser test](../frontend/e2e/session.spec.ts).
- [x] **1.3** Build account notifications with a local mail catcher and a separate Resend adapter. Reserve password recovery capacity and test quota exhaustion, throttling and safe logs. [Local evidence](BUILD.md#account-mail-checks) covers real PostgreSQL and simulated delivery. [Live checks](OPERATIONS.md#33-login-and-account-mail-setup) remain pending.
- [x] **1.4** Build email signup, password hashing, confirmation and resend. A link preview cannot consume the token. Verify expiry, replay and denial of unverified access. [Lesson](IDENTITY.md#14-email-ownership-and-passwords).
- [x] **1.5** Add login, logout, forgotten password and reset. Verify generic responses, throttling and revocation of existing sessions and any grants after a reset. [Lesson](IDENTITY.md#15-sessions-and-recovery).
- [x] **1.6** Integrate GitHub sign-in with a simulated provider. Test private or missing email, verified identity lookup, cancellation and collisions with existing accounts. [Lesson](IDENTITY.md#16-github-identity).
- [x] **1.7** Integrate Google sign-in with simulated identity tokens. Test invalid callbacks, a mismatched identity and provider downtime. Require explicit account linking. [Lesson](IDENTITY.md#17-google-identity-tokens).
- [x] **1.8** Finish account settings, verified email changes, reauthentication, linking, unlinking and session revocation. Block removal of the final usable sign-in method. [Lesson](IDENTITY.md#18-account-settings).

**Demo** — Sign in through all three local paths, recover a password and show that a previously signed-in browser loses access.

## Phase 2. Handles and hosted routing

**Goal** — A verified user can claim one name automatically. Covers C05, C06 and C14.

- [x] **2.1** Write a single normalizer and reserved-name policy for search, claims and aliases. Test case, whitespace, length boundaries, unsupported characters and system names. [Lesson](HANDLES.md#21-one-canonical-spelling).
- [x] **2.2** Build the public home page around a prominent name search and the derived domain suffix. Add help, throttling and accessible availability feedback without disclosing the owner. Show only working features in previews. [Lesson](HANDLES.md#22-public-search).
- [x] **2.3** Add transactional claims, account limits and unique database indexes. Run 50 verified accounts against one name. Expect one creation, 49 conflicts and no extra rows. [Lesson](HANDLES.md#23-competing-claims).
- [x] **2.4** Build the dashboard with ownership, derived links and the neutral hosted state. Add CV controls only when available. Verify a second account cannot manage the first user's name. [Lesson](HANDLES.md#24-the-owner-dashboard).
- [x] **2.5** Route one validated subdomain label locally. Test unpublished and unknown names, forged proxy headers, nested labels and denied dashboard access on public hosts. [Lesson](HANDLES.md#25-public-host-isolation).
- [x] **2.6** Build confirmed release, reauthentication, account cooldown and the name hold. Test that pending cleanup blocks reuse. Extend cleanup for DNS and permanent mail retirement in Phases 5 and 6. [Lesson](HANDLES.md#26-confirmed-release).

**Demo** — Race two browsers for a name, show the winner's dashboard and visit the neutral unpublished site.

## Phase 5. External DNS

**Goal** — The owner can point the same name to another host and return to hosted mode safely. Covers C02, C08, C10 and C17.

- [x] **5.1** Validate supported CNAME, address and scoped verification records. Reject reserved, private, unrelated and protected targets. Never fetch arbitrary targets from the server. [Lesson](DNS.md#51-validate-destinations).
- [x] **5.2** Preview the exact records and HTTPS responsibility. On confirmation, switch desired mode, reserve capacity and store the job atomically. Phase 4.2 adds snapshot withdrawal to this transaction. [Lesson](DNS.md#52-confirm-and-reserve).
- [x] **5.3** Build the durable PostgreSQL job runner with leases, revision checks, retry limits and recovery after restart. Simulate two workers and an outdated result. [Lesson](DNS.md#53-recover-interrupted-jobs).
- [x] **5.4** Implement fake and server-only Cloudflare adapters. Reconcile exact managed records after timeouts and partial success. Preserve unrelated records and avoid duplicates. [Lesson](DNS.md#54-reconcile-provider-records).
- [x] **5.5** Show pending, accepted, propagation and failure states with bounded retry. Test target changes and exhausted quotas while hosted pages remain available. [Lesson](DNS.md#55-review-changes-in-the-dashboard).
- [x] **5.6** Return to hosted mode, release or suspend a name. Require confirmed cleanup before reuse and serve a neutral page on return. Test mailbox independence in 6.2 and draft preservation in 4.5. [Lesson](DNS.md#56-withdraw-and-protect-a-name).

**Demo** — Switch a test user to an external host, simulate a lost response and restart, then return to an unpublished hosted page without duplicate DNS changes.

## Phase 6. Webmail

**Goal** — The claimed alias supports a private inbox, verified forwarding and bounded one-to-one sending. Covers C02, C08, C11, C12, C15, C17 and C20.

- [x] **6.1** Add mailbox ownership, alias lifecycle, message storage, quota reservations and privacy controls. Test isolation between accounts, restricted logs and independent account-mail limits. [Lesson](WEBMAIL.md#61-own-a-private-mailbox).
- [x] **6.2** Implement destination verification, routing capacity and alias activation with fake and Cloudflare adapters. Refuse unverified destinations and duplicate rules. Verify website mode changes leave an active alias alone. [Lesson](WEBMAIL.md#62-verify-forwarding).
- [x] **6.3** Build the small Email Worker and restricted resolve, inbound and forwarding-status endpoints. Reject stale credentials, the wrong envelope recipient, expired revisions and duplicate writes. [Lesson](WEBMAIL.md#63-authenticate-the-worker).
- [x] **6.4** Stream bounded mail into Spring, parse MIME safely and keep only safe text. Test HTML, attachments, oversized bodies, repeated events and distinct messages without identifiers. [Lesson](WEBMAIL.md#64-parse-bounded-mime).
- [x] **6.5** Forward the original to the verified destination. Track storage and forwarding separately. Simulate full storage, deactivation, ambiguous forwarding and temporary lookup failure. [Lesson](WEBMAIL.md#65-forward-once-per-decision).
- [x] **6.6** Build paginated Inbox and Sent, message view, read state, delete and retention notices. Verify automatic pruning, owner checks and quota display. [Lesson](WEBMAIL.md#66-read-private-messages).
- [x] **6.7** Build Compose and Reply with clear recipient confirmation. Derive sender identity on the server. Reject spoofed headers, bulk recipients and unsupported attachments. [Lesson](WEBMAIL.md#67-review-a-recipient).
- [x] **6.8** Queue outbound mail with idempotency, consent, suppression and atomic daily and monthly limits. Verify one deliberate send incurs one charge against the quota. [Lesson](WEBMAIL.md#68-reserve-a-send).
- [x] **6.9** Add the local relay and gated OCI SMTP adapter with TLS. Test rejection, cancellation, transient failure, uncertain acceptance, bounce and complaint handling. Never automatically resend after ambiguous acceptance. [Lesson](WEBMAIL.md#69-reconcile-relay-outcomes).
- [x] **6.10** Disable aliases and cancel pending sends immediately on suspension or release. Reconcile provider cleanup, permanently retire previously activated mail names on release and test attempted reuse beyond the normal hold period. [Lesson](WEBMAIL.md#610-retire-a-mail-name).

**Demo** — Receive and forward a synthetic message, reply through the test relay, check another account cannot read it, then release the name and verify permanent retirement.

## Phase 7. Authenticated MCP

**Goal** — An approved client uses tested account, handle and DNS services. CV tools follow their services in Phases 3 and 4. Covers C02, C08, C13 and C14.

- [x] **7.1** Connect the compatible Spring AI server to the main host using authenticated HTTP. Verify discovery metadata, issuer, audience and denial of anonymous tools. [Lesson](MCP.md#71-authenticate-every-request).
- [x] **7.2** Add client registration policy, authorization code with PKCE, consent, scoped tokens, expiry, rotation and revocation. Test invalid redirects and wrong-resource tokens. [Lesson](MCP.md#72-approve-a-client).
- [x] **7.3** Expose handle availability and account status. Verify scoped responses omit credentials, private mail and forwarding data. Keep unavailable CV and publishing tools and permissions out of discovery and consent. [Lesson](MCP.md#73-read-website-status).
- [x] **7.4** Implement claim through the tested handle service. Test invalid arguments, read-only grants, competing claims and denial of cross-account access. [Lesson](MCP.md#74-reserve-a-name).
- [x] **7.5** Build short-lived DNS change requests. Bind dashboard confirmation to the user, grant, exact payload and revision. Test rejection, cancellation, expiry and replay. Reuse this path for publishing in 4.5. [Lesson](MCP.md#75-review-a-dns-proposal).
- [x] **7.6** Finish connection settings, disconnect and client instructions. Verify with a local test client and the official Inspector. Confirm revoked grants stop working and webmail and administration stay inaccessible. [Lesson](MCP.md#76-verify-and-disconnect).

**Demo** — Authorize a limited client, claim a handle, approve a simulated DNS change in the browser and revoke the client. Confirm further requests fail.

## Phase 8. Operational preparation

**Goal** — Verify safety, reliability, cost controls and recovery before opening registration. Covers moderation (C16), capacity (C17), deployment and recovery (C18), quality (C19) and the remaining live checks across C01–C20. Follow the [operations guide](OPERATIONS.md) and retain its [release gate](OPERATIONS.md#7-release-gate) as the final checklist.

Finish 8.1–8.5 with the services already available. Extend their tests when the CV features land. Leave the release decision for 8.6–8.13.

- [x] **8.1** Implement protected admin setup, reports on handles, suspension and controlled restoration. Verify mailbox privacy and provider cleanup. Public CV pages will reuse the reporting service in 4.6. [Lesson](OPERATIONS-LAB.md#81-review-reported-handles).
- [x] **8.2** Implement account export, reauthenticated deletion, revocation and cleanup for existing data. Exercise retention and replay of deletions, suspensions and retired names. Review privacy and abuse notices. Extend export and deletion in 3.7 and 4.5. [Lesson](OPERATIONS-LAB.md#82-export-and-erase-an-account).
- [x] **8.3** Add private health, metrics, redacted logs, alerts and emergency feature switches. Test capacity limits, queue saturation and provider outages without exposing personal data or triggering purchases. [Lesson](OPERATIONS-LAB.md#83-operating-limits-and-alerts).
- [x] **8.4** Implement encrypted backups, retention and verified restore into isolated storage. Simulate a stale backup, missing key and corrupt archive. Demonstrate that deleted users and retired names stay disabled. [Lesson](OPERATIONS-LAB.md#84-rehearse-encrypted-recovery).
- [x] **8.5** Build pinned ARM64 images and checked deployment, migration, rollback and domain migration procedures. Rehearse a failed upgrade and rebrand in isolation. Preserve volumes and unrelated records. [Lesson](OPERATIONS-LAB.md#85-rehearse-a-closed-release).

**Demo** — Suspend and restore a test account, replay a deletion and recover the available services from backup. Repeat recovery with CVs and photos at the release gate.

## Phase 3. Private CV editor

**Goal** — Create and print a CV without claiming a name or publishing. Covers C07, C09, C13, C15, C16 and C19.

- [x] **3.1** Define the versioned CV format, typed API models, JSONB migration and size limits. Round-trip an incomplete draft and reject malformed or oversized input. [Lesson](CV.md#31-store-a-private-draft).
- [x] **3.2** Implement owner-only draft reads and saves with expected revisions. After service tests pass, connect `get_my_cv` and `update_my_cv` to the same paths. Check access scopes and reject stale updates. [Lesson](CV.md#32-protect-saves-across-clients).
- [x] **3.3** Build the guided form and shared live preview. Edit personal details offline, validate fields inline and switch between editing and preview on a phone. [Lesson](CV.md#33-edit-and-preview).
- [x] **3.4** Add education, experience, projects, skills and optional sections. Test keyboard reordering, entry and bullet limits, dates, long text and link restrictions. [Lesson](CV.md#34-organize-repeated-sections).
- [x] **3.5** Implement debounced autosave, ordered requests, retries and unsaved-change warnings. Simulate slow responses and network loss. A previous save cannot clear a later edit. [Lesson](CV.md#35-save-without-losing-edits).
- [x] **3.6** Resolve conflicts across two tabs and an MCP write. Offer explicit reload or merge while preserving unsaved local edits. [Lesson](CV.md#36-compare-two-revisions).
- [x] **3.7** Process one profile photo safely, remove metadata and enforce storage, dimensions and ownership. Test misleading formats and oversized files. Include drafts and media in export, deletion and restore tests. [Lesson](CV.md#37-protect-private-photos).
- [x] **3.8** Apply classic, modern, editorial and compact themes using shared tokens. Expose `list_cv_themes` through MCP. Test content, contrast, visibility and responsive layouts independently of the site appearance. [Lesson](CV.md#38-switch-cv-themes).
- [x] **3.9** Add native print and PDF output for A4 and Letter. Check selectable text, links, page breaks, grayscale, overflow and omission of application controls in Chromium. [Lesson](CV.md#39-print-a-private-cv).

**Demo** — Build a complete sample CV, recover from a conflicting edit, switch themes and save a PDF while everything remains private.

## Phase 4. Publishing

**Goal** — Only an explicitly approved snapshot becomes public. Covers C02, C06, C08, C10, C13, C14, C15, C16 and C19.

- [x] **4.1** Show an exact public preview, field and contact selections, indexing choice and consent. Confirm that private data stays excluded by default. [Review visible fields](PUBLISHING.md#41-review-visible-fields).
- [x] **4.2** Publish atomically at the expected draft revision. Reject stale, incomplete and external-mode publications. Verify later saves leave the snapshot unchanged and switching to external DNS withdraws it in the same transaction as the mode change. [Publish a saved revision](PUBLISHING.md#42-publish-a-saved-revision).
- [x] **4.3** Serve only published fields and referenced assets for an active hosted name. Verify owner boundaries and prevent deleting assets still in use. [Protect public reads](PUBLISHING.md#43-protect-public-reads).
- [x] **4.4** Render public HTML through Angular on Node using the shared CV renderer and a fixed internal API. Verify titles, canonical URLs, indexing and absence of private data in HTML and hydration data. [Render the approved website](PUBLISHING.md#44-render-the-approved-website).
- [x] **4.5** Replace, unpublish, suspend and delete snapshots. Verify export, cache removal and safe assets. Returning from external mode preserves the draft and requires republication. Add `request_publish` and `request_unpublish` through the tested MCP confirmation flow. Retest consent, revocation, expiry and replay. [Review connected client requests](PUBLISHING.md#45-review-connected-client-requests).
- [x] **4.6** Connect public CVs to abuse reporting. Test rate limits, deduplication, moderation and cross-origin isolation. Review publishing consent and verify restoration cannot republish deleted or suspended content. [Report and recover public pages](PUBLISHING.md#46-report-and-recover-public-pages).

**Demo** — Approve an MCP publication in the browser, edit a private draft, compare anonymous page source, then unpublish and recheck the public URL and photo.

## Release verification

Resume Phase 8 only after the editor and publication demos pass. Run the [release gate](OPERATIONS.md#7-release-gate) for the full installation, including previously deferred cross-feature checks.

- [x] **8.6** Run the complete C01–C20 local suite, including all deferred DNS, MCP, moderation, privacy and recovery cases. Review accessibility, responsive layouts, dependencies, licenses, secrets and documentation. Include real screenshots, contribution and security reporting guidance. [Local evidence and screenshots](ACCEPTANCE.md). External checks remain open below.

### Owner setup and live verification

Before each item, review the owner's existing setup, official service terms, quotas and rollback plan. The owner performs external changes. Use approved test identities and record sanitized results. A failed or unavailable check stays open.

- [ ] **8.7** Confirm repository slug and attribution, GitHub protections, hosted CI results and reporting settings. Check free VM, storage and backup eligibility before the owner prepares an isolated deployment with registration closed.
- [ ] **8.8** Verify real apex and wildcard routing, TLS, private host isolation and a controlled external record change and cleanup. Verify GitHub, Google, email confirmation and reset with controlled accounts.
- [ ] **8.9** Verify the actual inbound Worker, private inbox and delivery to a verified destination. Confirm disabled routes and retirement behavior.
- [ ] **8.10** Confirm outbound policy, approved domain and free allowance. Test real one-to-one sending, delivery, sender authentication and suppression with a consenting recipient. Keep sending disabled and C20 open if blocked.
- [ ] **8.11** Verify the deployed MCP endpoint with an approved target client, including consent, confirmation and revocation. Document only tested client support.
- [ ] **8.12** Measure concurrency, memory, latency, quotas and storage on the target host. Run a clean-host restore and rollback drill with external actions disabled. Record recovery time, data-loss window and unresolved risks.
- [ ] **8.13** Review C01–C20, the release checklist, interface and policies with the owner. Resolve outstanding failures, record explicit launch approval and verify the owner's rollout. Schedule ongoing checks for backups, quotas, certificates and provider changes.

**Demo** — Rebuild a working installation from a backup, show that privacy and ownership still hold, then review the launch evidence and any unmet requirements together.
