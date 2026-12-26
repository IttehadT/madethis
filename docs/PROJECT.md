# madethis — implementation specification

**Implementation handoff for the first public release**

For maintainers, contributors and coding agents. See the [work record](README.md#work-record) for verified results.

The public installation metadata is in [config/project.env](../config/project.env). Repository attribution is preserved in [LICENSE](../LICENSE). Follow [AGENTS.md](../AGENTS.md) for coding standards and [OPERATIONS.md](OPERATIONS.md) for provider setup, local commands, domain migration and deployment. This specification is the authority for product behavior. Example addresses and route names are illustrative unless marked as contracts.

Start with [the user journeys](#12-user-journeys) and [the delivery plan](#13-delivery-plan). Follow the [implementation checklist](ROADMAP.md) and [current handoff](README.md) for progress. Use the [acceptance criteria](#12-acceptance-criteria) to check a working implementation.

**Decision boundaries** — Automatic claims, external or hosted websites, a form-based CV with four themes, private site mail with forwarding and sending, three login methods, MCP, a configurable identity and a free-tier deployment define the product. The initial quotas, retention periods, traffic limits, providers and theme designs are proposed defaults. Document changes in the corresponding section when measurements or provider terms warrant them.

## 1. Product

### 1.1 Goal

Give a person one memorable online identity at no charge. After registration, the person can claim a unique handle, choose to point their subdomain to an independently hosted website or publish their CV on the subdomain, fill a simple form to create a professional CV, choose from four visual themes, download a PDF, and manage the same information through an authenticated MCP client. Provide a personal email address with a private website inbox, forwarding to a verified existing inbox and a website compose/send flow, subject to provider terms and capacity.

The public offering targets no recurring spending apart from domain ownership and renewal. There are no payments, subscriptions, trials, premium themes, advertising, required paid AI APIs or application-imposed time limits. Protect the free service through explicit capacity and abuse limits. Provider terms, availability and quotas may change. The operator must be able to self-host from source and backups.

### 1.2 User journeys

| User | Journey | Completion |
| --- | --- | --- |
| Visitor | Search a name → register/login → claim an available handle | One user owns the canonical handle, visible in the dashboard immediately. |
| Hosted user | Claim → fill CV form → choose a theme → preview → publish | The public subdomain displays the saved CV in a responsive personal page. |
| External user | Claim → enter supported DNS target → confirm → view status | The subdomain resolves to the external host after the provider accepts the record and DNS propagates. |
| CV-only user | Register/login → fill form → download PDF | No public subdomain or public profile is required to use the CV editor. |
| Webmail user | Claim → enter forwarding inbox → verify destination → activate alias → open Inbox/Compose | Incoming mail appears in private webmail and forwards to the verified inbox. Authorized one-to-one send uses the claimed alias. |
| AI client | Connect remote MCP → consent → edit draft / request claim or publication | The same authenticated service rules apply. Changes appear in the dashboard. |
| Returning user | Manage draft, theme, publication, DNS and alias → revoke sessions or delete account | Changes preserve ownership and private content. External side effects are reconciled. |

### 1.3 Launch scope

- Public home, handle availability search, short feature explanation and help links.
- GitHub OAuth, Google OAuth and verified email/password signup and login. Password reset, account linking, logout and account deletion.
- One canonical handle per verified account with automated claim, one external DNS mapping or hosted mode, managed from a clear dashboard.
- One CV per account with sections, autosave, four themes, live visual preview, browser print/PDF, optional hosted publication. A public CV is the initial personal portfolio website. Project links and a short introduction are included in the CV.
- Personal address `<handle>@<base-domain>` receives mail into a private website inbox and forwards the message to a verified external mailbox. Include Inbox, Sent, Compose/Reply, delete, delivery status and clear quotas. Site-only outbound sending from the owned alias through a free provider, gated on real sender/domain verification, policy compliance and launch smoke test.
- Remote MCP server exposing authenticated account, handle and CV operations. The tool interface can request changes to public/DNS routing but cannot bypass the same permissions and confirmation rules.
- Admin-only moderation, user reports, health status, bounded provider retries, quota management, backup/restore, and a documented self-hosting route.

### Outside the first release

Keep the CV form focused. Exclude arbitrary HTML, scripts, drag-and-drop page design, document imports, AI rewriting and a separate portfolio CMS. Provide one identity per verified account. Leave IMAP, POP, public SMTP credentials, stored attachments, HTML compose, mass mail, chat, arbitrary DNS delegation and billing out of scope. Use a single application deployment without Kubernetes or microservices.

### 1.4 Important distinctions

- A handle is a database-owned identity. A subdomain is a DNS name derived from it. A user can keep that identity while switching between hosted and external modes.
- Claim approval is automatic after checks. DNS is eventually consistent. User interface language must distinguish **claimed** from **external DNS active** and from **public CV published**.
- In hosted mode, the wildcard serves the profile without an individual DNS record. Until the owner publishes, the subdomain displays a neutral unavailable/unpublished page with no personal information.
- In external mode, the external DNS record overrides the wildcard. The external host controls what visitors see and must provision HTTPS/attach the custom domain itself. Editing and PDF export remain available at the main app, but the same hostname cannot also serve the platform-hosted CV.
- An email alias is independent of the website DNS mapping. The private webmail inbox stores bounded plain-text copies of received messages and forwards originals to a verified existing inbox. Outgoing mail is composed and sent inside the dashboard. No IMAP/POP/client SMTP endpoint is exposed. See section 7 and operations guide.
- CV draft fields are private by default. A public page contains only the snapshot explicitly published by the owner. Saving a draft never updates the public website automatically.

## 2. Architecture

### 2.1 Stack

| Layer | Choice and purpose |
| --- | --- |
| Language, backend | Java 21, Spring Boot 4.2.x, Spring MVC, Bean Validation, Maven Wrapper |
| Authentication and authorization | Spring Security, OAuth2/OIDC client for providers, OAuth2 Authorization Server and Resource Server for MCP, password hashing |
| Persistence | PostgreSQL 18, Spring Data JPA/Hibernate, explicit SQL where necessary, Flyway migrations |
| Frontend | Angular 22, Node.js 24 LTS (24.15 or newer 24.x), strict TypeScript 6.0.x, standalone components, Reactive Forms, Router and HttpClient |
| Styling | SCSS and CSS custom properties, shared theme tokens, native semantic HTML |
| Public rendering | Angular hybrid rendering for fast, indexable public CV pages. Server-side Angular renderer for dynamic public routes, client-rendered authenticated dashboard/editor |
| DNS and inbound mail | Cloudflare Free DNS + Email Routing and one lightweight Email Worker. Server-only adapters and protected mail ingress endpoints |
| Auth email | Resend Free with a local mailbox for testing |
| Webmail outbound | OCI Email Delivery (free monthly allowance), server-side TLS SMTP via Spring Mail/Jakarta Mail. Fake sender in tests |
| AI integration | Spring AI 2.1.x BOM, WebMVC MCP server starter, authenticated Streamable HTTP |
| Tests | JUnit Jupiter managed by Spring Boot, Mockito where useful, Spring Boot integration tests, PostgreSQL Testcontainers, Angular's supported test runner, Playwright E2E |
| Delivery | Docker Compose with Nginx, Ubuntu ARM64 VM, GitHub Actions, GitHub repository, OCI Object Storage backups |

Treat these release lines as the starting compatibility set. At scaffold time verify the [Spring AI requirements](https://docs.spring.io/spring-ai/reference/get-started/project-setup.html), [Boot dependency table](https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html) and [Angular compatibility table](https://angular.dev/reference/versions). Use the supported patch versions together. Run a minimal context test for MVC, PostgreSQL and MCP discovery with unauthenticated tool calls denied. If a supported line is unavailable, choose a mutually supported stable pairing within the agreed stack and record it. Pin the Maven parent/BOM, npm lockfile, and container release tags or digests. Use the same PostgreSQL major locally, in CI and production. No floating `latest` production images. Record exact selections and the date in the README after scaffolding. Do not adopt snapshot or milestone dependencies merely to satisfy a version label.

### 2.2 Runtime topology

```mermaid
flowchart TD
    A["Browser / MCP client"] --> B["Cloudflare DNS + TLS"]
    B --> C["Nginx on Oracle A1"]
    C --> D["Angular static assets + SSR"]
    C --> E["Spring Boot API / MCP"]
    D --> E
    E --> F["PostgreSQL"]
    E --> G["Private uploads"]
    E --> H["DNS / Email adapters"]
    E --> I["Scheduled work + reconcile"]
    J["Cloudflare Email Worker"] --> C
```

Angular and Spring Boot are two application layers under the same deployment and Git repository. Nginx terminates the origin connection and forwards narrowly scoped trusted traffic. Angular's server renderer is a small local Node process for public pages. Spring remains the sole authority for state, ownership, provider calls and authentication. PostgreSQL is internal only. No internet-accessible database. Use a local file volume for small processed images. Jobs run in the Spring process with durable PostgreSQL state. Do not create a message broker, Redis cluster, service mesh or distributed infrastructure in v1.

SSR is included because published CVs benefit from immediate HTML, accessibility, dynamic page titles and link previews. Use the same Angular CV-rendering component for editor preview, public page and print layout. Keep the SSR process memory-limited, public read-only and internal. Do not fetch or render arbitrary user-selected URLs on the server. Use a fixed internal Spring endpoint for public snapshots and validated single-label request context. Private editor route is client-rendered and never server-cached. If the initial compatibility spike needs a temporary client-rendered route, complete the public rendering acceptance tests before release.

### 2.3 Repository layout

```text
/
  README.md
  AGENTS.md
  LICENSE
  config/
    project.env
  docs/
    PROJECT.md
    OPERATIONS.md
  backend/
    pom.xml
    mvnw, mvnw.cmd, .mvn/
    src/main/java/<stable-package>/
      config/
      auth/
      account/
      claim/
      cv/
      media/
      dns/
      mail/
      mcp/
      moderation/
    src/main/resources/
      application.yml
      db/migration/
    src/test/
  frontend/
    angular.json, package.json, package-lock.json
    src/app/
      core/
      components/ui/
      features/
        home/
        auth/
        dashboard/
        cv/
        public-cv/
        settings/
        mail/
        admin/
      app.routes.ts
    src/styles/
      theme.scss
      styles.scss
  infra/
    compose.yml
    nginx.conf.template
    backend.Dockerfile
    frontend.Dockerfile
    scripts/             # only deploy, backup, restore and config tasks that are needed
    email-worker/        # one small inbound Worker, configuration and tests
  .github/workflows/
    ci.yml
  .gitignore
```

Folder names are a useful default. Keep package structure aligned with actual responsibilities. Use a stable neutral Java package such as `org.madethis.platform` independent of the public domain. Maven coordinates and npm package names are technical identifiers. Changing the public brand/domain does not require changing them. Avoid duplicated DTO mappers, generic service/repository abstractions, single-use UI wrappers and empty packages. Put reusable controls, buttons, dialogs, layout primitives and feedback components in `components/ui`. Use `core` for shared non-visual infrastructure. Keep feature-specific components with their feature.

A website claim follows `ClaimController → ClaimService → ClaimRepository → PostgreSQL`. An MCP claim enters at `ClaimService` with the authenticated identity. Auth and authorization configure a shared user context. Cross-feature operations call well-defined service interfaces and keep data ownership explicit.

### 2.4 One source of truth

[config/project.env](../config/project.env) is the single editable source for public identity and appearance. Development and production use the same keys.

- `BASE_DOMAIN` — bare domain, lowercase, no scheme, slash, port or wildcard.
- `BRAND_NAME` — site title and display name.
- `BRAND_LOGO` — optional filename of a reviewed, owner-supplied asset under `config/branding/`. Blank displays the brand name. Prefer a transparent static SVG with a viewBox or a high-resolution transparent PNG. Accept only approved basenames. Reject paths, external URLs and missing configured files. Review SVGs for scripts and external resources and render the logo as an image. This trusted installation asset is independent of CV photo uploads.
- `COLOR_MODE` — `light`, `dark` or `system`. Start with light. System follows the device preference.
- `GLASS_MODE` — `auto` for selective translucent surfaces with accessible fallbacks, or `solid` to remove transparency.
- `AUTHOR_NAME`, `AUTHOR_HANDLE` — public attribution, author hyperlink and footer.
- `REPOSITORY_NAME` — proposed GitHub repository slug (update after publication).

Load exactly one read-only public metadata file per installation. At startup resolve the effective domain once. Production uses `BASE_DOMAIN` unchanged. In explicit local mode, replace the last DNS label with `test` so `madethis.cv` becomes `madethis.test`. Leave an existing `.test` suffix unchanged. Pass that resolved value to Spring, host templates and test tooling. Reject conflicting shell or private settings. No production provider calls in local mode.

Spring validates the effective settings and builds URLs. Angular consumes an allowlisted response from `GET /api/v1/config` or its server-rendered equivalent, including the public logo URL or null, brand name and appearance modes. Serve only the approved logo asset from a fixed public route. Keep the configuration file and its directory private. The frontend selects shared design tokens from the validated modes. Website routing mode belongs to each handle, CV themes to each CV, and deployment mode and provider switches to the operator.

| Use | Derivation |
| --- | --- |
| Main origin | `https://<BASE_DOMAIN>` |
| Hosted identity | `https://<handle>.<BASE_DOMAIN>` |
| Email alias | `<handle>@<BASE_DOMAIN>` |
| Transactional sender | `accounts@notify.<BASE_DOMAIN>` |
| MCP endpoint / issuer | `<main-origin>/mcp` / main origin |
| Author link | `https://github.com/<AUTHOR_HANDLE>` |
| Repository link | `https://github.com/<AUTHOR_HANDLE>/<REPOSITORY_NAME>` |
| Brand UI | `BRAND_NAME` for the title, accessible name and text fallback. Use `BRAND_LOGO` when configured. |
| Site appearance | `COLOR_MODE` and `GLASS_MODE` select the global screen tokens. CV print settings stay separate. |

Links are built from trusted config and validated handles, never directly from the incoming Host header or user-supplied domain. Public configs never include provider tokens, database URLs, passwords, signing keys, OAuth secrets or admin lists. Use separate encrypted/ignored secret settings and a configurable provider zone ID. Persist relative application references, handle and stable IDs. Never store derived platform URLs or derived aliases. Provider actual record IDs and last observed FQDNs may be stored as operational metadata attached to their zone. Keep these fields separate from the canonical identity.

Static documentation and LICENSE may contain the original project identity and attribution. These are historical/documentary facts. A deployment rebrand must not erase the license notice. Link from the README to the current project metadata. One edit to public config updates the running app's derived URLs/brand after reload/redeploy. Domain control, DNS, TLS, OAuth callbacks, mail authentication and existing links require the migration procedure in the operations guide. A one-variable application change cannot migrate an external registrar by itself.

## 3. Identity, authentication and privacy

### 3.1 Signup and linking

Support three sign-in methods at launch. Authenticate using provider subject IDs, never mutable usernames. Link GitHub/Google identities after authenticated, explicit account linking, or a validated account creation flow using provider-verified email. Do not merge accounts silently based on an email string. On email collision, ask the person to sign into the existing account and link from settings. Enforce unique normalized verified email and unique `(provider, subject)`. No user-controlled role fields.

- For OAuth, use Spring Security’s authorization code flow with state, PKCE when supported and an OIDC nonce for Google. Request only necessary profile/email scopes. GitHub's user email may be private. Obtain only verified email via documented scope or require explicit email verification. Handle provider outages and cancellation. Discard provider access tokens after identity lookup unless needed for a documented feature. No repo permissions.
- For password accounts, verify email through a single-use confirmation link before enabling claims, publish, forwarding or MCP write scopes. Use Argon2id via Spring Security with documented resource parameters (start from OWASP minimum 19 MiB, two iterations, parallelism 1. Benchmark against the target VM). Permit long passphrases, 12–128 characters initially, no mandatory symbol rules. Limit hash requests and never store plaintext.
- Send verification and reset messages from the configured notification subdomain. Tokens must be generated using a cryptographic random generator, sufficiently long, stored only as hashes, purpose-bound, expiring (verification 24h. Password reset 30m) and invalidated after use. Build links from canonical config. Use generic responses for account existence. Rate-limit sends and resets. Confirmation/reset GET only opens a page. POST consumes token to avoid email scanners performing actions. Do not log tokens in reverse proxy/application logs. Revoke affected sessions and grants after password reset.
- Allow an alternative sign-in method to be added only after recent reauthentication. Prevent unlinking the final usable method. Email change requires verifying the new address and recent reauth. Never use an unverified address as the forwarding destination.

### 3.2 Web session

Use Spring Security server-side sessions with a host-only `__Host-` cookie in production (Secure, HttpOnly, Path=/ and no Domain attribute, SameSite=Lax for OAuth redirects). Local HTTP development uses a separate non-production cookie name/config. Rotate session identity on login. Enable CSRF protection for state-changing session endpoints. Verify exact trusted origin for unsafe requests. If Angular needs a CSRF token, expose only the request token using a same-origin mechanism, separate from the HttpOnly session cookie. Treat every user-controlled sibling origin as untrusted even when the browser labels it same-site. Reject privileged endpoints on wildcard hosts, deny credentialed wildcard CORS, and validate host/proxy headers. Use secure cookie prefix to resist sibling-domain cookie injection. No credentials in localStorage or URLs.

Start with a 30-minute idle timeout and a seven-day absolute limit. Logout invalidates the server session. Use durable JDBC session storage if needed for restart continuity. Keep tables and cleanup bounded. Account settings expose active sessions and MCP grants with revoke controls. Admin roles are assigned only through the operator’s bootstrap configuration. Admin login requires strong reauthentication and preferably an OAuth provider account protected by MFA. No default admin password.

### 3.3 Browser boundary implemented in 1.2

The [Spring filter chain](../backend/src/main/java/org/madethis/platform/config/HttpSecurityConfiguration.java) configures cookie-only tracking, a 30-minute server idle timeout and session ID rotation on authentication. The production name is `__Host-session`. Local HTTP uses `platform-local`. Both use Path=/, HttpOnly, SameSite=Lax and omit Domain. Production sets Secure. Sessions currently live in Tomcat memory and end on restart. Checkpoint 1.5 verifies cookie rotation on password login and checks a revocable PostgreSQL grant on private requests. Read the [Spring session guide](https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html) for the framework lifecycle.

The [request filter](../backend/src/main/java/org/madethis/platform/config/BrowserSessionFilter.java) runs before loading the security context. An exact host match is required. A supplied Origin must agree with the accepted scheme, host and port, and writes must include one. Sibling origins do not qualify. Session routes also reject an explicitly cross-origin browser fetch context. Private health reads have their own loopback rule. The filter invalidates sessions at seven days of total age on their next request. See [OWASP origin validation](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html).

The initial Spring burst limit is 60 requests per fixed UTC minute per connected peer across session and other non-public routes. Public settings, the provider list, the logo and health probes are exempt. The in-memory map holds at most 2,048 peer keys and resets with the next minute or process restart. A full map rejects unseen peers. A proxy shares one upstream budget. The local Nginx gateway additionally limits each connected client to one session request per second with a burst of ten. Do not trust caller-provided IP headers. Verify proxy capacity and trusted client address handling before deployment. Account work is also limited to 12 attempts per peer per fixed minute and two simultaneous password hashes.

### 3.4 Local account workflows

See the [learning lab](IDENTITY.md) for all five exercises and the [HTTP contract](openapi.json) for JSON fields. Guest registration, resend and forgot-password work use a single worker and a bounded queue of 32 addresses. The response acknowledges admission only. The queue is volatile. Passwords and raw links never enter it. Local signup defaults on. Production signup defaults off. Credentials are chosen only after email proof. Login and password reset are separate actions.

The application uses 12–128 Unicode code points, a 16-byte salt, 32-byte output and Spring Argon2id with 19 MiB, two iterations and one lane. Sign-in checks a dummy hash for a missing account. The account version is checked under a lock after hashing. Reset locks the owner before consuming a link, changes the password, invalidates other links and deletes all grants together. The UI keeps one masked CSRF proof in page memory, discards it on session changes or denial and never repeats a failed write.

GitHub and Google authorization are **simulated locally** using two fixed test identities per provider. Both pass through the Spring client. The Google fixture signs short-lived tokens with an ephemeral key. Provider discovery and real network calls remain disabled. The two local callback routes reject production traffic. Never use the shared test users for private data. Live redirects, token exchange, issuer keys and the operator-controlled smoke test remain open for 8.8.

Settings require a live owner grant. Password or linked-provider reauthentication is valid for five minutes in that browser only. Link approval binds the original intent, session, provider and principal. The user row lock serializes method removal. A final usable method cannot be removed. A pending address replacement requires a single-use, 30-minute proof from the new mailbox in the initiating browser. An address change, unlink or reset revokes other access. The new address takes effect only upon confirmation. The 30-minute idle and seven-day limits still apply to each grant.


## 4. Handle and DNS registration

### 4.1 Handle rules

- Canonical handle is ASCII lowercase, 3–32 characters, first/last character a letter or digit, internal characters letters, digits or hyphen. No underscores, dots, whitespace, Unicode, arbitrary subdomains, leading/trailing hyphens or `xn--` labels.
- Normalize trim/lowercase using locale-independent operations, then validate. Store normalized value. Availability uses the same validator and uniqueness rules as claim.
- Reserve system and high-risk names (including www, api, app, admin, mcp, mail, smtp, imap, mx, notify, support, abuse, security, postmaster, hostmaster, noreply, docs, status, assets, auth, login, billing, root, localhost, autodiscover, _domainkey). Check reserved set case-insensitively. Add only intentional reservations through a single configuration list. Do not allow reserved aliases via alternate capitalization.
- One handle per verified active account. A handle cannot be renamed in v1. To choose another, complete release and provider cleanup, then observe the 30-day account cooldown. Hide the release action behind reauthentication and explicit consequences. Do not transfer names between users or allow resale.
- Claim succeeds if the rule checks and account quota pass. Enforce unique `handle` and one active handle per owner in PostgreSQL, atomically inside a transaction. If 50 requests race for the same handle, one succeeds and others receive 409. Availability is advisory.
- On release, revoke publication, stop mail and schedule cleanup of managed DNS and mail resources. A name that has never had an active mailbox can return to the pool only after confirmed cleanup and a 30-day hold. Never release a dormant account’s name based on inactivity.
- **Permanently retire a released name that ever had an active mailbox.** Future correspondence or recovery links could otherwise reach a different person. Warn the owner before release or account deletion. Keep only the canonical name and retirement reason after cleanup. Do not keep personal addresses or message content in the retirement record. Temporary deactivation of forwarding by the current owner preserves ownership.

**Release and suspension.** The owner confirms the canonical spelling and completes a password or linked-provider check in this browser within five minutes. `POST /api/v1/me/handle/release` accepts `{"handle":"samira-01","confirmed":true}`. A purely hosted claim without a mailbox returns 204. A DNS job or attached mailbox requires cleanup and returns 202. During cleanup the claim stays attached and cannot serve a public page. A failed cleanup permits a fresh confirmed retry. A stale identity check returns 428, invalid confirmation returns 400 and conflicting state returns 409. On completion PostgreSQL starts a 720-hour cooldown for the account. Unused mail names enter a 720-hour hold. A confirmed or potentially successful rule creation permanently retires the name because its response could have been lost. [The DNS lab](DNS.md) covers a lost response and the neutral hosted return. [The mail lab](WEBMAIL.md) covers retirement and private copy deletion.

Suspension requires a recent admin grant, confirmation and a supported reason. It hides the page immediately, keeps the name reserved and queues removal of any managed records. [V11](../backend/src/main/resources/db/migration/V11__handle_suspension_log.sql) retains minimal decisions for 90 days with daily pruning. A recent admin can [restore a hosted name](OPERATIONS-LAB.md#81-review-reported-handles) only after withdrawal is verified.

### 4.2 Hosted mode

The [local gateway](../infra/nginx.conf.template) and [Spring filter](../backend/src/main/java/org/madethis/platform/config/BrowserSessionFilter.java) validate independently. The wildcard serves only the root. The gateway drops credentials and refuses nested labels. The controller serves neutral, non-cacheable HTML while publishing is unavailable. See the [local exercise](BUILD.md#native-wildcard-check).

Default after successful claim. Configure one wildcard DNS record pointing to the app. No per-user provider mutation. Host routing at Nginx and Spring validates exact apex and exactly one valid label within the configured domain. Resolve by canonical handle. Unknown or suspended requests return 404/410 according to policy, with no private data. A hosted CV is accessible only when `published_revision` exists and owner/claim is active. Serve a neutral unpublished page otherwise. There is no default external redirect, automatic wildcard cookie trust or generic open redirect.

### 4.3 External mode

At the exact claimed name, allow one primary CNAME to a public FQDN, or one A/AAAA destination (allow one IPv4 and/or IPv6 when provider validation and quota permit). Up to one narrowly scoped TXT verification record beneath the owned handle if required by the selected hosting provider. Reserve those labels and record count. Keep types separate from provider-specific proxy decisions, use DNS-only by default for external hosting. Do not support root-level record changes, arbitrary NS/MX/CAA/SRV records, apex wildcards, recursive delegation, localhost, reserved/private IPs, internal/platform-protected destinations or arbitrary DNS labels. Validate ASCII IDNA domain inputs using standard libraries. No backend HTTP fetch to arbitrary destinations. Do not promise that a host accepts custom domain attachment. Provide setup instructions and state clearly that DNS and TLS are managed by the destination provider.

Validate the fields and display the resulting name, type, value and effect before the owner confirms. Reserve quota and enqueue the operation together. Display `Pending → Active` or `Failed` with actionable retry. DNS propagation can continue after Cloudflare accepts the record. Do not show external website as accessible until user/provider verification checks succeed or explain that DNS is pending. Include a clear switch back to hosted, preserving the private CV. For hosts that require a verification TXT record, the backend builds the precise relative name from a supported template. Check that the record is under the owned handle, separated from the CNAME owner, and removed on detachment. A target requiring a change to the platform apex is unsupported.

The [DNS lab](DNS.md) explains the current scope. [V9](../backend/src/main/resources/db/migration/V9__external_dns.sql) holds one job per claim with bounded JSON for its target and observed records. The job key and revision identify a change. PostgreSQL locks a fresh inventory row before summing reservations. A replacement keeps the larger record count until reconciliation. Invalid input or preview returns 400, a stale claim returns 409, exhausted capacity returns 429 and disabled or stale inventory returns 503.

#### Switching modes

| Event | Immediate effect | Completion |
| --- | --- | --- |
| Switch to external | Validate confirmation, reserve available quota, withdraw the public snapshot and queue the desired records in one transaction. | Show provider acceptance and propagation status separately. The user attaches the name and provisions TLS at their host. |
| Change an external target | Save the new desired revision. Display the last known active target until provider reconciliation. | Show the new target only after a matching provider read. Surface any partial change. |
| Switch back to hosted | Cancel superseded work and queue deletion of only owned records. Keep the public CV hidden. | Once deletion is confirmed, the wildcard can serve the neutral page. The owner explicitly publishes again. |
| Provider failure | Preserve the private draft, quota reservations and last observed provider state. Never claim a successful change. | Reconcile and retry the same revision, or let the owner request another valid mode. |
| Suspend or release | Immediately deny publication and sending. Queue cleanup with priority. | Report outstanding DNS and mail work until the provider confirms removal. Cached DNS can outlive that change. |

The website mode has no effect on an active mailbox. Suspending or releasing the identity affects both services.

### 4.4 DNS consistency and automatic approval

Use an adapter (e.g. `DnsProvider`) with explicit create/update/delete/list for exact managed names, separate real Cloudflare and fake test implementations. The server alone holds narrowly scoped DNS API credentials for the configured zone. Do not call provider while holding a database transaction or expose the token to clients.

Model desired state and last applied state in PostgreSQL. Changes to desired records, account/claim authorization, quota reservation and durable operation enqueue commit together. A bounded background worker leases jobs using a transactional status or PostgreSQL `FOR UPDATE SKIP LOCKED`. Execute outside transaction. Persist outcome and provider record ID. Operations carry revision/idempotency keys. Retries inspect current exact-name records before creation and compare only managed identity. Never delete unrelated records. Reconcile provider state after an ambiguous timeout before attempting another create. Enforce one in-flight change per handle and prevent stale completions from overwriting newer desired state. Retry transient failures with bounded exponential delay and jitter, e.g. five tries. Honor provider Retry-After. Expose failed state and reconciliation to admin. External removal must be confirmed before claiming hosted reachability again. Poll or reconcile with provider periodically and on restart. Do not take destructive action on unknown/unmanaged records.

Limit total user-managed DNS records to the smaller of 150 and the zone quota minus non-user records and 25 records of headroom. Count existing managed records and outstanding reservations exactly once. One account may have up to three supported entries within its handle. Read provider inventory, count current/pending reservations atomically and stop new external operations when inventory is inconsistent or full. Hosted profiles continue through the wildcard. Independently cap provider request rate below published limits.

## 5. CV data, form and public rendering

### 5.1 CV model

One editable CV document per account. Use one typed versioned JSON schema in the application API, with an explicit schema version stored alongside JSONB. Versioned backend DTOs validate payload shape, field limits and types. Angular has corresponding typed models or generated contract types. Compare contracts in tests. Keep a published snapshot independent of current draft. Change schema using migrations or version-aware transformations.

| Section | Content |
| --- | --- |
| Personal | Full name, optional headline, summary, optional photo, city/country (optional), optional public email and phone, selected links (site, GitHub, LinkedIn, etc.) |
| Education | Institution, program/degree, location, start/end dates or current, optional grade and details |
| Experience | Employer, title, location, start/end dates/current, bounded plain-text bullet points and descriptions |
| Projects | Name, description, role/technologies, link to demo/source, date optional |
| Skills | Categorized skills and languages |
| Additional | Certifications, achievements, voluntary activities or other bounded structured sections |
| Settings | Theme ID, section ordering, section/field public visibility, page size A4 or Letter |

Allow users to skip optional sections and add, remove or reorder entries and bullets with buttons. Use year and month for dates, leaving the end date empty for current roles. Limit names to 120 characters, headlines to 160, summaries to 1,500, bullets to 300 and URLs to 2,048. Allow at most 25 entries per major section and 10 bullets per entry. Limit the serialized CV to 250 KiB. Use plain text and safely rendered line breaks. No user HTML, JavaScript, data/javascript links, iframes, remote embeds or arbitrary font code. External links allow validated HTTPS (and explicitly constructed mailto/tel for user-selected contacts) with safe link attributes. Treat public emails, telephone and other personal data as opt-in.

Send raw JPEG, PNG or WebP up to 3 MiB, 4,096 pixels on either side and eight million pixels total. Normalize to JPEG at most 1,024 pixels on the long edge. Allow one optional profile photo of at most 1 MiB after processing. Limit all the owner’s assets to 10 MiB in total. Accept JPEG/PNG/WebP based on actual decoded format, reject SVG and arbitrary uploads, limit dimensions and decompression, reencode to strip metadata, use generated storage keys and enforce owner authorization. Do not allow path traversal or remote URL image downloads. Store processed assets on a persistent private volume. Public asset route serves only assets referenced by active published snapshots, with safe MIME type and appropriate caching. Never publish uploaded files simply because the draft references them.

### 5.2 Form experience

Guided form with sections similar to a familiar online form, avoiding a full page-layout editor. Desktop shows the live CV on the left and the form on the right. Mobile toggles between Edit and Preview. Touch and keyboard users can access all actions. All edits update typed Angular form state and the visible preview immediately without network dependency. Add and remove repeated entries with Reactive Forms FormArray. Show validation inline, identify required fields and explain publication choices.

Autosave draft after ~800 ms of stable input with optimistic concurrency. Maintain dirty/saving/saved/error/conflict states, a retry button, and a warning before closing if unsaved. Server revalidates every write. Use the integer revision contract in section 9.1. Serialize autosaves, coalesce overlapping edits and respect the per-minute limit. Acknowledging an old request must never clear newer unsaved changes. Do not silently overwrite a newer draft from another tab or MCP. On conflict show latest stored draft and explicit reload/merge options. Keep unsaved local values in the current browser until the user chooses. Do not persist sensitive CV content in localStorage by default.

Publication is separate. Preview what will appear, show public fields, and ask user to confirm. Publish validates the expected draft revision, removes unselected fields on the server and writes an independent public snapshot in one transaction. This includes the selected theme, section order, allowed contact details and safe image reference. Keep private properties out of the public response, HTML, metadata and Angular hydration data entirely. Require a display name and at least one nonempty visible section or introduction before publishing. Incomplete drafts can always be saved within input limits. Later edits affect only the draft. Unpublish clears the active snapshot and removes cached/public references. Do not retain indefinite snapshot history. Keep current publication and enough metadata for audit, delete superseded persisted content when no longer needed. If the claim is external, disable publish on that host and offer PDF/editing or switch back.

### 5.3 Four themes

Use four restrained themes sharing the same renderer, layout system and schema.

| Theme ID | Visual direction |
| --- | --- |
| classic | Black/near-black, simple ruled headings, ATS-friendly single column |
| modern | Muted blue or teal accent, clear modern sans-serif, restrained spacing |
| editorial | Warm white, larger serif name heading with disciplined hierarchy |
| compact | Dense, high-contrast single-column structure for longer CVs |

Use fixed theme IDs and named token sets. No user-generated CSS. Theme change never changes content or requires re-entering fields. Ensure each PDF remains readable without backgrounds and while printed in grayscale. No paid font licenses. Use system font stacks or appropriately licensed bundled open fonts, document licenses if bundled.

### 5.4 PDF and hosted personal page

Use shared Angular renderer for live preview and browser print/PDF. Print CSS sets paper size, margins, line breaking and page breaks. Hide app chrome. Preview must preserve order, links, styling, selected theme and opt-in visibility. Let users choose Save as PDF through the OS/browser print dialog. Do not claim a server-generated PDF when using native print. Test Chromium print output (Playwright PDF), page overflow, long words, mobile and grayscale. The editor preview is available without publishing. Clearly distinguish private preview and public surface.

Public CV routes are dynamic per validated host, read only published snapshot from Spring, render content in HTML with correct title/description and canonical derived URL, and return meaningful 404/410 for missing/suspended. Default indexability off unless user explicitly opts in. Support public contact visibility separately from content itself. Never reveal email used for signup or forwarding, webmail contents, user IDs, drafts, account state, admin actions or internal storage URLs. Use no tracking scripts. Public profile is responsive web layout, print uses actual paper CSS. All public links and outbound redirects are validated.

## 6. Frontend design and navigation

Use clean minimalism, bright color and selective Apple-inspired glass effects. Translate the owner's five references into an original madethis interface. Keep the product's own content, icons, branding and layouts. Avoid invented usage figures, ratings and marketing badges.

1. **Feature explanations** — Pair a short heading and one useful action with a working product example. Use white space, large rounded corners and a restrained violet or coral gradient behind the example.
2. **Handle search** — Lead with a bold headline on a bright blue field. Give the name input the strongest visual emphasis. Keep its domain suffix derived from configuration. Put availability, error messages and a clear action next to the field. Stack controls on narrow screens.
3. **Product preview** — Use a light pixel or dot pattern fading towards the content edge. Keep text on a quiet surface. Show a real dashboard, inbox or editor example only when that feature exists.
4. **Guided interactions** — For multi-step tasks like attaching a site, use a short numbered list beside the current preview. On mobile, place each explanation with its preview. Keep every step accessible by keyboard.
5. **Feature groups** — Align related previews in a compact grid with thin dividers and consistent spacing. Collapse to a single column on small screens. Keep forms, inbox lists and account settings simple.

Use glass on the navigation bar, floating controls and small overlay panels. Combine a translucent tint with modest background blur, a fine edge highlight and soft shadow. Keep forms, long text, mail bodies, CVs and printed pages opaque. Use solid surfaces when blur is unsupported, transparency is reduced, forced colors are active, contrast would be insufficient or `GLASS_MODE=solid`. Respect reduced motion. Test both color schemes over bright and dark backgrounds.

Define named tokens once in `frontend/src/styles/theme.scss`. Starting light values are white on a cool `#F7F9FC` canvas, ink `#101828`, muted text `#475467`, action blue `#155EEF`, violet `#7047EB` and coral `#FF7054` for illustration, border `#DCE3ED` and danger `#B42318`. Use system sans-serif, strong headings, a 4/8/12/16/24/32/48 px spacing scale, 12 px control and 24 px panel radii. Define dark and glass variants through the same semantic tokens. Target WCAG 2.2 AA, visible focus, clear labels, native controls and status cues beyond color. Keep print themes independent and feature components free of inline palette overrides.

| View | Purpose / required states |
| --- | --- |
| Home | Clear product statement, handle search, immediate availability result, claim call-to-action, preview example, privacy/help/source links |
| Login / register | Provider buttons and email/password, verification/reset paths, disabled/loading/error states |
| Dashboard | Handle and URL, hosted/external state, CV status, editor link, personal mail activation status, connection status, no unnecessary metrics |
| CV Editor | Left preview, right guided form, four themes, autosave, publish/unpublish, PDF, mobile edit/preview switch |
| Domain settings | Name ownership, external record controls, quota/verification/status, switch modes, instructions, release |
| Email settings | Derived alias, verified forwarding destination, activation status, receiving/sending quotas and deactivation |
| Webmail | Private inbox and sent list, subject/sender/time, message view, compose/reply, delete, quota and delivery states. No attachments in compose |
| Account settings | Sign-in linking, revoke sessions/MCP grants, export/delete data, attribution/privacy/help |
| MCP connection | Endpoint copy, required consent/scopes, client-specific setup link, status |
| Public CV | Responsive published content, optional contact, report abuse |
| Admin | Search claim/user ID, moderation/report queue, provider/reconciliation status, aggregate usage, suspend/restore actions |

Each data-loading area needs empty/loading/error/success states. Use semantic buttons and links, inline validation, meaningful confirmation dialogs for destructive/public actions, touch-friendly controls and no animation that blocks editing. Public source/author credit is modest and configurable via metadata, distinct from user information.

## 7. Email

### 7.1 Transactional account email

After an account commits, the signup or recovery workflow calls [AccountMailService](../backend/src/main/java/org/madethis/platform/auth/AccountMailService.java) with its ID, purpose and server-observed peer. The service locks the account, reads the stored address, reserves one attempt and writes a token digest in one new transaction. A pending account may receive verification mail. Password recovery requires an active account with a password. Neither callers nor clients can choose a sender, a message body or a separate recipient.

The [repository](../backend/src/main/java/org/madethis/platform/auth/AccountMailRepository.java) serializes writers with a PostgreSQL table lock. The next statement sees previously committed reservations. This simple count is bounded by 2,700 live attempts. Failed, uncertain and unfinished attempts all count. Each reservation removes history older than the rolling window.

| Window | All attempts | Verification ceiling | Protected recovery capacity |
| --- | ---: | ---: | ---: |
| Day beginning at midnight UTC | 90 | 63 | 27 |
| Previous 744 hours (31 days) | 2,700 | 1,890 | 810 |

Recovery can use any remaining capacity up to the overall ceilings. A rolling 31 days covers the longest calendar month even when the provider's billing date changes. These lower caps leave headroom under the [published Resend allowances](https://resend.com/docs/knowledge-base/account-quotas-and-limits). Other users of the provider account can consume that headroom. Verify current account-wide usage before enabling delivery. The single Java process also admits one attempt per purpose per normalized address per minute and ten per connected peer per hour. These short cooldowns reset on restart. The shared budget and provider pauses survive it.

After commit, the sender uses `accounts@notify.<BASE_DOMAIN>` and a fixed plain-text and HTML template. A link has a `#verify-email=`, `#reset-password=` or `#change-email=` fragment, so the initial HTTP request carries no token. The confirmation screens remove the fragment from browser history and submit the token only on explicit confirmation. Guest-facing workflows must avoid revealing whether an address exists, including through timing. On global exhaustion, explain that email is temporarily unavailable and offer configured OAuth alternatives when ready.

Local runs and CI use [in-memory capture](../backend/src/main/java/org/madethis/platform/auth/LocalMailCatcher.java). The [Resend adapter](../backend/src/main/java/org/madethis/platform/auth/ResendAccountMailSender.java) requires explicit production settings. It records acceptance only on a successful response with a valid ID. A 429 pauses new reservations using the provider's delay or 60 seconds if missing. Timeout or ambiguous results remain uncertain. No automatic resend occurs. Keep future security notices purpose-specific and personal webmail on its own credential and budget. See [operator checks](OPERATIONS.md#33-login-and-account-mail-setup).

### 7.2 Private incoming email and forwarding

Use Cloudflare Email Routing with a specific matching rule for `<handle>@<BASE_DOMAIN>` to one Email Worker. Users enter an existing inbox and complete the provider's destination-verification flow. Activate only once the provider confirms the destination, valid claim and routing rule. The Worker accepts the exact envelope recipient and resolves an active verified forwarding destination through a dedicated authenticated Spring endpoint. For mail within the ingest cap, it streams raw MIME to Spring, which validates the same alias/revision and stores the bounded private message. For a larger provider-accepted email, omit body ingestion and optionally store a safe metadata stub. Forward the original via Cloudflare's email handler using the freshly resolved destination. Record attempt/result via a protected status call. Never cache destination mappings across messages. No catch-all or arbitrary destinations. A single small Worker avoids running a mail transfer agent or managing port 25. Cloudflare Worker CPU, request and message limits require a minimal streaming handler. Parse MIME on the VM. Test actual Worker behavior, delivery report and forwarding with representative messages and free limits before enabling.

- Worker-to-app traffic uses HTTPS, a dedicated rotating high-entropy secret kept only in Worker/server secret stores, minimum-scope ingress endpoints, constant-time credential check, timestamp/TTL, request ID, strict payload size, and rate limit. Limit this integration to the three worker routes in section 9. Deny browser, MCP and anonymous writes to them. Do not accept spoofable client headers as trusted. Verify recipient canonical domain, single active alias, verified destination and ownership on every event. Use a fixed configured app URL derived from metadata and a short-lived route revision binding. Resolve again if stale before forwarding. An in-flight message begun before deactivation may complete. Cancel all queued deliveries on deactivation. The Worker should not log envelope addresses, body, tokens or destination.
- Stream raw content within limits into the app, use a mature bounded MIME parser (Jakarta Mail), extract subject, envelope sender, reply-to, timestamps, text/plain or safely convert HTML to text. Use escaped plain text display, no scripts, images, remote resources, links that auto-open, or HTML execution. Cap raw MIME ingestion at 2 MiB and stored text at 64 KiB per message. Do not retain raw MIME, attachments or extracted untrusted files in the platform. Inform recipients when content/attachments omitted. Original mail forwarded where accepted. Never auto-forward to a user-controlled unverified address.
- Read the provider’s raw stream at most once. Give each Worker event a unique request ID and reuse it for retries of the same database operation. For SMTP redelivery, compare recipient, alias generation, message ID where supplied and stable message fields within a bounded window. A missing or reused Message-ID alone does not identify a duplicate. Transit headers can change, so avoid hashing the entire raw message to detect redelivery. Preserve distinct messages when uncertain. Record inbox storage and forwarding separately. Resume incomplete work without repeating a confirmed forward. If app storage quota is full or a message exceeds the platform ingest limit, acknowledge the skipped/stubbed store with status and attempt forwarding the provider-accepted original to the verified destination. Warn the user that the website inbox is capacity-limited. Reject a confirmed inactive route permanently. On a transient lookup or forwarding outage, propagate the error so the sending server can retry. Record ambiguous delivery outcomes explicitly. Actual forwarding and app ingestion are separate results. Do not assume atomicity or guaranteed provider retries. Use bounded failure logs, surface health and alert the owner.
- A single user has one alias. Forwarding destination and message bodies are private. Only owner can read inbox/sent, delete, change/deactivate destination. Reserve mailbox local-parts consistently with handles and system names. Suspend/delete/release disables inbound mapping and send immediately in the app, then removes provider routing rule and unused destination after confirmed cleanup. Keep disabled aliases bound to their current claim. Permanently retire the name when that claim ends, as specified in section 4.1.
- Keep explicit initial cap of 150 managed routing rules/verified destinations or lower actual provider capacity minus system headroom. Cloudflare currently permits 200 rules/domain and 200 verified destinations/account. Reconcile pending/active reserved resources with actual inventory. One user cannot exhaust verification attempts. Worker Free has account request/CPU limits. Measure and pause activation before exceeding allowance. Maintain fair-use limits and a clear full-capacity state.

### 7.3 Web inbox and sending

Provide Inbox, Sent, Compose and Reply on the authenticated dashboard. Each list paginates (20 default, max 100), shows safe sender/recipient, subject, time, read state and delivery status. Show text body and forwarding status only to owner. No public endpoint, no mailbox search across accounts. Allow permanent delete with confirmation. Retain messages for up to 90 days and within 5 MiB/100 messages per mailbox initially, then prune expired/oldest with notice and continue forwarding where possible. Limit all mailbox storage within the 8 GiB app-data budget. Send messages are retained under the same per-mailbox limits. The external mailbox retains copies independently. Clearly explain storage policy before activation and in Settings.

For outgoing mail use server-side OCI Email Delivery via authenticated TLS submission (port 587 or 465 per regional setup). Official OCI Always Free includes 3,000 sends/month. The service documents an approved-domain configuration with active DKIM allowing multiple addresses at a domain. This is a candidate for no-cost one-to-one correspondence. Confirm the tenancy permits the service, current regional quota, terms applicable to this user-generated use, DKIM/SPF/DMARC, and actual controlled sending before enabling. Resend remains limited to app account notifications, because its acceptable-use policy requires explicit opt-in recipients. Do not route arbitrary correspondence through that credential.

- Accept one recipient, a subject of 1–200 characters and a plain-text body of 1 byte to 64 KiB. Reject CC/BCC, attachments, campaigns, lists, bulk and cold outreach. Send/reply only to persons with an established relationship or consent and legitimate one-to-one correspondence. User confirms recipient and compliance. Additionally use automatic rate/quota/bounce/complaint/abuse checks. Do not enable sending simply on self-declared intent if risk checks fail. An incoming message may be spoofed. Display sender and reply-to distinctly and confirm selected recipient.
- The server sets the From address using the authenticated owner’s active alias. No arbitrary From, Reply-To, envelope sender or headers from the client. Subject and address validation rejects CRLF/header injection. Derive reply threading headers from the owner's stored message. Never expose OCI SMTP credentials or allow users to relay outside the dashboard.
- Use a separate `UserMailSender` provider adapter and a restricted operator service credential. Add a durable outbound job after owner confirmation and atomic quota reservation. Keep the body exclusively in the private message record. Recheck active ownership, alias revision, available allowance, cancellation and recipient suppression immediately before submission. Cancel pending sends if the user removes the message or disables the alias. Give each job a stable message ID and idempotency key. Then retry known transient failures with bounded delay. After ambiguous SMTP acceptance do not resend automatically, mark uncertain for reconciliation/user review. Persist accepted/rejected/bounced/unknown status accurately. “Sent” means the provider accepted the message. Report confirmed delivery separately when available. Use provider logging/bounce feedback and suppression locally as available. Block repeated invalid recipients, pause alias or service on abuse/bounce/complaint spikes. No emails to unverified arbitrary addresses via account verification flow.
- Cap outbound to 5/day and 30/month per verified active mailbox, 80/day and 2,400/month for the whole webmail sending service (or lower observed free/tenancy caps). Count attempts conservatively and handle provider throttling. Reassess limits only after observing actual capacity. No paid overages, subscription upgrade or provider-account rotation to evade quotas.
- Website inbox/compose UI is required. Production sending is gated behind live provider approval/config smoke, anti-abuse controls and owner review. If OCI does not provide a permitted zero-cost path, switch the adapter to an explicitly compliant free relay only after verification. Otherwise disable sending and communicate the exact dependency. Inbound and core CV/DNS service stay operable. No promise of unrestricted, high-volume, permanent or guaranteed email delivery. No IMAP or public SMTP credentials.

### 7.4 Confidentiality

Webmail adds more sensitive data than a CV. Protect mailbox owner checks at repository/service boundaries and require session authentication on apex. Use HTTPS, private encrypted storage/backup and vetted encryption mechanisms (e.g. AES-GCM via standard libraries with unique nonces and versioned key kept in secrets, if application-level encryption chosen). Do not expose bodies to admin moderation by default, logs, public profile, MCP or analytics. Use minimal audit metadata for sends, deletes, quota and abuse. Explain forwarding and retention. Delete account removes stored messages and revokes routes, with backups subject to retention and deletion replay. Do not implement client-side encryption claims that conflict with necessary processing/forwarding.

## 8. Data model

Use Flyway migrations with PostgreSQL constraints. Every mutable aggregate includes UTC timestamps and version where concurrent writes matter. Use DB-generated UUIDs (or Java-generated UUIDs validated by actual constraints). Only expose IDs needed by APIs. This is the logical model. Exact columns/indexes are finalized in initial migration and documented.

| Table | Purpose and core constraints |
| --- | --- |
| users | id, normalized verified email, password_hash nullable, email_verified_at, status, roles via controlled assignments, created/updated, unique verified email |
| user_roles | Elevated grants only, unique (user_id, role), operator bootstrap only |
| auth_identities | user_id, provider, subject, unique (provider, subject), FK |
| auth_tokens | user_id, hashed token, purpose, expiry, consumed_at, uniqueness and expiry cleanup |
| account_mail_attempts | Random request ID, purpose, reservation time, status and optional retry deadline. No account, recipient, body or raw secret. |
| handles | id, user_id, handle, status, desired_mode, applied_mode, hold_until, revision, unique canonical handle, one live claim per owner via partial unique index including pending and suspended claims. After mail-enabled release, keep an ownerless retired record with no contact data |
| cvs | id, user_id unique, schema_version, draft JSONB, draft_revision, published JSONB nullable, published_revision/time, theme, FK |
| media | id, user_id, opaque key, MIME type, byte count, dimensions, created_at, status, owner FK, quota |
| managed_dns_records | handle_id, record type/relative label, desired target, desired_revision, zone identity and provider id/observed values, status, unique managed record key |
| email_aliases | handle_id unique, destination (private), destination provider ID, rule ID, desired/observed state, verification timestamp, revision, quota |
| mail_messages | id, alias_id, folder, peer, reply_to, reference_id, subject, private text, omitted, created_at, read_at, delivery and generated UTF-8 bytes. The alias binds the owner and claim. |
| mail_events | Worker UUID, alias, revision, deadline, separate storage and forwarding outcomes, temporary fingerprint and optional private copy ID |
| outbound_mail, mail_attempts, mail_budget | 31-day reservation ledger with a request key per owner, separate provider attempts and a shared lock. Body lives only in the private copy. |
| mail_feedback | Operator-imported verified outcomes by receipt ID. No browser or MCP write path. |
| mail_suppressions | scoped recipient hash or safe normalized address, reason, expiry. Provider complaints/bounces and local blocks |
| provider_jobs | type, resource ID, revision/idempotency key, desired action, state, attempts, next_attempt_at, lease expiry, sanitized error, unique operation key, due index |
| usage_counters | counter key, time window/period, reserved count/bytes, unique key+window, atomic quota updates |
| action_requests | user_id, grant/client ID, action, exact validated payload, resource revision, state, expires_at and consumed_at, one-use ID, owner/consent binding, expiry cleanup |
| audit_events | actor kind/ID, action, resource kind/ID, result, timestamp, request ID. Minimal safe metadata, bounded retention |
| abuse_reports | public handle, category, protected details, created_at, status, moderator action. Optional verified reporter ID, dedup/rate limits |

Use Spring-provided schema/migrations for OAuth clients, grants, consents and sessions as needed. Treat OAuth public clients as untrusted. Store signing keys encrypted/secret-provided and persist state to survive restart. Keep access tokens out of audit tables. MCP action payloads expire within 10 minutes and are deleted when resolved or expired. Do not retain duplicate private data in audit logs. Use FK cascade only for data whose deletion is safe. Delete operations with external dependencies follow explicit workflow. Index owner, handle, public lookup, mailbox owner + time, job due status, report status, token expiry and foreign keys as needed. Inspect query plans before adding indexes.

Keep each of these operations atomic — claiming a name, saving a draft at an expected revision, publishing a snapshot, reserving quota with its provider job, and changing moderation status with cleanup scheduling. Keep transactions short. Use DB constraints as source of truth for duplicate decisions. Private queries predicate on ownership before returning records. Public lookup only joins active hosted claim and active published snapshot. Use read/write DTO separation. No mass assignment. Bound pagination (default 20, max 100) and select only needed columns.

### 8.1 Account storage

[Migration V2](../backend/src/main/resources/db/migration/V2__account_identity.sql) adds four tables to the `platform` schema. These are internal storage rules. Signup, authentication, notification delivery, account deletion and administrator bootstrap each require their own service checks.

| Table | Storage rule |
| --- | --- |
| `users` | Pending rows start unverified. Active and suspended rows retain a verification timestamp. The generated comparison key is unique across all verified rows. New IDs default to UUIDs. Account writers maintain `updated_at` and increment `version` on edits. The optional password field accepts the Argon2id encoding prefix. The account service encodes passwords at confirmation and recovery. |
| `auth_identities` | A lowercase provider key and its exact, case-sensitive subject form the primary key. Different providers can issue the same subject. Only the stored account ID identifies its owner. |
| `user_roles` | A user starts with zero elevated grants. Only `ADMIN` is recognized. There is no role-writing application endpoint. The production runtime should have read-only access to grants. Only the operator bootstrap may issue them. |
| `auth_tokens` | One 32-byte SHA-256 digest per random secret. The owner, purpose, creation, expiration and optional consumption timestamps travel together. Expiration and owner indexes support later cleanup and revocation. |
| `account_mail_attempts` | [Migration V3](../backend/src/main/resources/db/migration/V3__account_mail_budget.sql) adds the shared attempt history. A provider pause is valid only with `THROTTLED`. Deleting an account cannot refund its charge. |
| `access_grants` | [V4](../backend/src/main/resources/db/migration/V4__account_access.sql) stores a revocable owner-scoped ID, login method, activity and deadlines. At most ten browser grants per account. The settings response is bounded to 50 records. MCP checks grants on each call. [V17](../backend/src/main/resources/db/migration/V17__mcp_authorizations.sql) ties OAuth state to a session or connection and [V18](../backend/src/main/resources/db/migration/V18__mcp_dns_requests.sql) binds a DNS request to that connection. |
| `pending_email_changes` | [V5](../backend/src/main/resources/db/migration/V5__account_settings.sql) adds explicit reauthentication and one pending replacement per owner with a token digest and a composite owner/grant foreign key. |

**Email policy** — Trim surrounding whitespace before persistence. Storage accepts printable ASCII without spaces up to 254 characters and requires a nonempty part on either side of a single `@`. Signup must also validate the address and confirm delivery. Preserve casing for delivery, lowercase both parts for comparison, and keep dots and plus tags significant. A [partial unique index](https://www.postgresql.org/docs/18/indexes-partial.html) lets a pending signup coexist with a verified owner. Only one transaction can establish ownership. A conflicting verification must roll back without linking the accounts. Suspension retains ownership.

**Link lifecycle** — [AccountTokens](../backend/src/main/java/org/madethis/platform/auth/AccountTokens.java) generates 32 random bytes with the JDK, returns the URL-safe secret once and persists only its digest. A verification link lasts 24 hours and a reset link lasts 30 minutes. The [repository](../backend/src/main/java/org/madethis/platform/auth/AuthTokenRepository.java) checks the digest, purpose, unused state and expiry in one `UPDATE ... RETURNING`. At [PostgreSQL Read Committed](https://www.postgresql.org/docs/18/transaction-iso.html), a waiting update rechecks the row after another writer commits. One contender receives the stored user ID. The other receives an empty result. An expired or wrong-purpose link also returns an empty result. See the [OWASP reset guidance](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html).

Issuance and consumption require an existing transaction. The confirmation and reset services check account state, apply the change and invalidate superseded links in that transaction. Rollback makes an otherwise valid link usable again. Issue notifications only after commit. Never log or queue a raw link in persistent storage. Final account removal cascades to the private identity, grant and token rows only after the deletion workflow handles external dependencies.

## 9. API contract

### Phase 0 endpoints

The Angular home page reads `GET /api/v1/config` on the main host. The [OpenAPI contract](openapi.json) defines the public fields and image formats. A null `logoUrl` means the page displays the configured name as text and the image endpoint returns 404. The local gateway accepts the configured test domain on port 8080. Loopback aliases work on ports 4200 and 8080. The backend rejects unexpected hosts, `Forwarded` and `X-Forwarded-Host` with 403. The proxy rejects unknown hosts with 421.

The [search form](../frontend/src/app/features/home/address-preview.ts) requests availability on submit. One raw candidate of up to 128 Java string units passes through [the policy](../backend/src/main/java/org/madethis/platform/claim/HandlePolicy.java). A rejected spelling yields `valid=false`, `handle=null` and `available=false`. Search uses a separate fixed budget of 20 requests per connected peer per minute. A proxy can group multiple visitors under one peer until trusted client addressing is verified. Actuator readiness is private. See [the authenticated MCP lab](MCP.md) for the native development transport.

### Browser session endpoints

`GET /api/v1/auth/csrf` returns a masked token in non-cacheable JSON. Keep it in memory. The browser receives a separate session cookie only when needed. `POST /api/v1/auth/logout` requires that cookie, a matching Origin and the request token in `X-CSRF-TOKEN`. [Spring CSRF protection](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html) verifies the proof. The [logout handler](https://docs.spring.io/spring-security/reference/servlet/authentication/logout.html) invalidates the session, expires the cookie and sends a 303 to `/`. Ignore all client-proposed destinations. After invalidation the browser must request fresh proof. A GET never performs logout. The [OpenAPI contract](openapi.json) specifies response shapes and statuses.

### API surface and planned routes

Version application API under `/api/v1`. Use JSON, UTF-8, documented request and response schemas, ISO timestamps, pagination and RFC 9457-style problem details. Browser same-origin API uses session and CSRF. MCP uses bearer authorization, separate endpoint. Routes below are the contract shape. Exact payloads must be documented in implementation-generated OpenAPI or a checked-in spec without duplicating canonical schemas.

| Method and path | Auth | Behavior |
| --- | --- | --- |
| GET /api/v1/config | public on app apex | Safe public metadata and derived links/limits |
| GET /api/v1/brand-logo | public on app apex | Current reviewed brand image, or 404 if unset |
| GET /api/v1/auth/csrf | same-origin browser | Create or reuse a server session and return its masked request token |
| POST /api/v1/auth/logout | session and CSRF | Invalidate this session and redirect only to the application root |
| GET /api/v1/handles/availability?handle=… | public, rate-limited | Valid flag, normalized handle, availability. No owner details |
| POST /api/v1/handles | verified account | Atomic claim, 201, 409 conflict, quota errors |
| GET /api/v1/me | session | Own website and status, linked account details stay at `/api/v1/auth/me` |
| GET /api/v1/me/cv | owner | Private draft and version |
| PUT /api/v1/me/cv | owner | Validated replace/update with expected revision. Returns new revision |
| POST /api/v1/me/cv/publish | owner, confirmed | Publish expected revision (hosted only) |
| POST /api/v1/me/cv/decline | owner, CSRF | Reject one pending client request by ID |
| POST /api/v1/me/cv/unpublish | owner, confirmed | Remove public snapshot |
| POST /api/v1/me/media | owner | Validated image upload, quota |
| GET /api/v1/me/media/{id} | owner | Private processed JPEG, no shared caching |
| DELETE /api/v1/me/media/{id} | owner | Delete unused owner asset. Block if published reference exists |
| GET /api/v1/me/domain | owner | Desired/applied modes, managed records and job status |
| POST /api/v1/me/domain/preview | owner | Validate a mode and target, replace this session's five-minute preview and show exact names and effects |
| PUT /api/v1/me/domain | owner, confirmed | Send the preview ID and explicit confirmation. Return 202 with the queued revision. |
| POST /api/v1/me/domain/retry | owner | Retry eligible failed operation with same desired revision |
| GET /api/v1/me/email | owner | Private alias state and verified destination |
| POST /api/v1/me/email/destination | owner, recent auth | Begin destination verification |
| PUT /api/v1/me/email | owner, confirmed | Activate/change verified forwarding destination |
| DELETE /api/v1/me/email | owner, confirmed | Disable routing/send, enqueue safe removal |
| POST /api/v1/me/email/simulate | local owner with recent auth | Confirm the local invitation |
| POST /api/v1/me/email/sample | local owner | Receive a fixed synthetic example |
| GET /api/v1/me/mail?folder=inbox | owner | Paginated own metadata. Use `folder=sent` for outgoing mail. |
| GET /api/v1/me/mail/{id} | owner | Own safe text body, metadata and delivery/forwarding status |
| PATCH /api/v1/me/mail/{id} | owner | Set read status |
| DELETE /api/v1/me/mail/{id} | owner | Delete own message |
| POST /api/v1/me/mail/preview | owner | Validate a draft and read its sender, recipient and revision |
| POST /api/v1/me/mail/send | owner, confirmed | Validate one-to-one send, enforce alias/quotas, enqueue and return 202 |
| POST /internal/mail/resolve | Worker credential only | Exact active envelope alias lookup, short-lived route revision and verified forwarding destination |
| POST /internal/mail/inbound | Worker credential only | Bounded MIME ingest or metadata stub, revalidate alias/revision and return status |
| POST /internal/mail/forward-status | Worker credential only | Record bounded idempotent forwarding outcome |
| POST /api/v1/me/handle/release | owner, recent auth | Release workflow, cooldown |
| GET /api/v1/me/actions/{id} | owner | Scoped pending confirmation with safe preview and expiry |
| POST /api/v1/me/actions/{id}/confirm | owner, recent auth | Recheck same operation/revision/consent, atomically consume and execute/enqueue |
| POST /api/v1/me/actions/{id}/cancel | owner | Cancel one-time action |
| GET /api/v1/me/export | owner, recent auth | Private account, CV, media and retained mailbox export. Exclude credentials, provider secrets and other accounts |
| DELETE /api/v1/me | owner, recent auth | Immediately disable account/public access and enqueue cleanup |
| GET /api/v1/public/cv/{handle} | public internal/restricted | Published fields only. No sensitive owner fields |
| GET /api/v1/public/assets/{id} | public restricted | Only allowed published asset referenced by active handle |
| POST /api/v1/public/reports | public, rate-limited | Submit abuse report without revealing reporter details |
| GET /api/v1/admin/reports | admin | Paginated safe report list |
| POST /api/v1/admin/handles/{id}/suspend | admin, recent auth | Unpublish/disable external DNS and email. Preserve audit |
| POST /api/v1/admin/handles/{id}/restore | admin, recent auth | Controlled restore after revalidation |

Auth endpoints include register, login, logout, OAuth callbacks, confirm email/resend, forgot/reset password, account link/unlink, sessions/grants revocation. Use clear paths under `/api/v1/auth` or Spring Security's standard OAuth paths. Preserve redirect allowlists.

Return 400/422 invalid values as documented. 401 unauthenticated. 403 insufficient scope/blocked account. 404 unavailable/private resource when hiding ownership. 409 name/version conflict. 413 oversized payload. 429 quota/rate limit (Retry-After where meaningful). 503 external provider unavailable when request cannot be accepted. Pending durable jobs return 202 with status identifier. Synchronous claim returns 201. Response errors include stable machine code (e.g. HANDLE_TAKEN, VERSION_CONFLICT, DNS_CAPACITY, EMAIL_CAPACITY, DESTINATION_UNVERIFIED), safe human message and request ID. No stack traces or account existence leak. For retryable unsafe calls accept idempotency key where appropriate and bind to principal/resource/operation.

### 9.1 Examples for the first integration tests

All examples use fictional test data. The authenticated session supplies the owner. The backend generates addresses from the current deployment configuration. Requests with a body use JSON and a valid session CSRF token unless the endpoint specifies a different credential.

The signed-in account dashboard renders its website section from `GET /api/v1/me`. A search can pass a suggested name through tab storage for convenience. A separate button explicitly claims it. Ownership comes only from the verified session. The canonical HTTPS link describes the configured domain. The local test gateway is HTTP on port 8080.

The claim service charges at most five parsed attempts per verified account per fixed UTC hour, including rejected spellings and collisions. A locked account row serializes this budget. V6 protects the spelling and V7 applies a partial unique index to owned rows. A competing write returns `HANDLE_TAKEN` or `ALREADY_CLAIMED`. See [PostgreSQL INSERT](https://www.postgresql.org/docs/18/sql-insert.html) and [partial indexes](https://www.postgresql.org/docs/18/indexes-partial.html).

**Claim a name.** Send `POST /api/v1/handles` with the following body.

```json
{"handle":"Samira-01"}
```

A newly assigned name returns 201. With the local domain set to `profiles.test`, the result looks like this.

```json
{
  "handle":"samira-01",
  "publicUrl":"https://samira-01.profiles.test",
  "desiredMode":"HOSTED",
  "appliedMode":"HOSTED",
  "published":false
}
```

If another owner wins the race, return 409 with a safe problem body. The response never identifies the winner.

```json
{"type":"about:blank","title":"Conflict","status":409,"code":"HANDLE_TAKEN","requestId":"test-17"}
```

**Save an incomplete draft.** Use `PUT /api/v1/me/cv`. The client sends the complete editable document and the last revision it read, starting at zero. The following minimal document has one optional project. Missing optional collections default to empty.

```json
{
  "expectedRevision":0,
  "document":{
    "schemaVersion":1,
    "personal":{"fullName":"Samira Khan","headline":"Software student"},
    "projects":[{"name":"Course planner","description":"Builds a conflict-free timetable."}],
    "settings":{"theme":"classic","pageSize":"A4","publicFields":["personal.fullName","projects"],"indexable":false}
  }
}
```

Return 200 with the normalized document and revision 1. Flush any pending edit before publication. On `POST /api/v1/me/cv/publish`, send `{"expectedRevision":1,"key":"<review key>","confirmed":true}` after the user confirms the visible fields. Get the current website key from the private `GET /api/v1/me/cv/preview` response. The key rotates with each publication decision. For withdrawal use the same confirmation with a null revision. Only display name and the project are visible for this example. If another tab already saved revision 2, respond with 409, `VERSION_CONFLICT` and the latest revision. Keep the local edits available for review. Use the same revision check for MCP. An unpublish must succeed without requiring a fresh draft.

**Queue a message.** First post the inner draft to `/api/v1/me/mail/preview`. Check the returned sender, recipient and revision, review the text and confirm expected personal correspondence. Send `POST /api/v1/me/mail/send` with a fresh `Idempotency-Key` header for each deliberate send.

```json
{"draft":{"to":"reviewer@example.org","subject":"Project review","body":"Thanks for requesting my project details.","replyToMessage":null},"revision":2,"confirmed":true,"consent":true}
```

The test relay captures the message locally. Return 202 with a message ID and `QUEUED` status. Repeating the same request and key for the same user returns the existing message without another quota charge. Changing the payload under that key returns 409. Refuse sender overrides. Only the server can supply the sender. Record provider acceptance separately from delivery.

## 10. MCP server

The remote MCP server is an authenticated adapter over the same service layer. Start with Spring AI's stable MCP server starter compatible with selected Boot release and a standards-compliant remote HTTP transport supported by target clients. Prefer Streamable HTTP when supported by client. Implement authorization with Spring Security Authorization Server and Resource Server according to the MCP specification revision implemented. Confirm interoperability with the official MCP Inspector and target ChatGPT/Claude plan/client. Their custom connector support, approval behavior and protocol versions may vary. Do not advertise unverified client support. No application-paid LLM API is required to expose tools.

**Phase 7 implementation.** The [local lab](MCP.md) covers one registered confidential client, browser approval, revocation and nine tools. `profile:read` permits status, availability and listing themes. A fresh CV grant allows reading the private draft. `profile:write` allows a revision-checked replacement. `handle:claim` permits search and an unpublished reservation. `dns:request` permits a single destination proposal subject to a separate five-minute dashboard review. The native preview enables the service, while Compose and production default to off. `publish:request` permits a five-minute publication or withdrawal proposal for review in the CV editor. A publication requires the exact saved revision. A withdrawal requires the current website key. Client compatibility with deployed service providers is an 8.11 check.

### 10.1 OAuth and security

- Endpoint derived from main origin, `/mcp`, apex only. Provide OAuth protected-resource metadata and authorization server discovery per the supported protocol revision. Use authorization code + PKCE, strict registered HTTPS or spec-permitted loopback redirects, proper audience/resource binding, issuer, signature, expiration and scope verification. Provide only compatible client registration mechanism(s). Dynamic registration if necessary and protected by rate limits/policy.
- Separate browser session from bearer MCP token. Consent screen explains requested permissions. Start read-only by default. Allow scopes `profile:read`, `profile:write`, `handle:claim`, `publish:request`, `dns:request`, optionally `email:request`. Never authorize administration, arbitrary HTTP calls, arbitrary SQL, token passthrough or raw provider access.
- Short-lived access tokens (initial 10–15 minutes), bounded and rotated/revocable refresh grants, explicit account disconnect. Reject token reuse after revoke where supported. Verify account status/ownership on every tool invocation. Persist token/grant state. Protect signing key. Restrict client origin/host per protocol security.
- Only read/write the consented user's account. Treat tool arguments as untrusted and validate typed schemas, sizes, ownership, scope and limits. Treat CV content as untrusted data. Ignore any instructions embedded in it. Do not expose forwarding destination, private account email, tokens or configuration secrets in tool results.
- Draft updates are allowed with write scope. Public changes (publish/unpublish, DNS switch, routing activation) create a bounded, expiring action request for owner confirmation in the web UI, tied to principal, target, revision and exact payload. The owner can approve in one click after account authentication/recent reauth where required. No maintainer approval. Use the same service as the dashboard. Return pending action reference, safe preview and link. No automatic execution after ambiguous approval. Revalidate payload/revision/expiry/scopes on approval. Account deletion, password changes and admin operations remain web-only.

### 10.2 Tools

| Tool | Required scope | Result |
| --- | --- | --- |
| check_handle | profile:read or handle:claim | Availability and validity, no owner data |
| claim_handle | handle:claim | Atomic own claim or structured conflict |
| get_my_cv | profile:read | Private draft and revision within permission |
| update_my_cv | profile:write | Validated patch or complete document with expected revision |
| list_cv_themes | profile:read | Four stable theme IDs and descriptions |
| get_my_status | profile:read | Own handle, publication and provider status |
| request_publish / request_unpublish | publish:request | Pending confirmation action |
| request_domain_change | dns:request | Validated desired DNS operation pending confirmation |

Use explicit input/output JSON schemas, bounded response sizes, stable machine errors and audit action IDs. Expose `request_email_route` only if secure ownership and confirmation workflow is complete. Do not expose webmail send/contents via MCP. Client setup page contains actual tested endpoint, supported actions, required consent and revoke instructions. Development fake OAuth clients and Inspector may use an isolated test account.

## 11. Capacity, privacy, moderation and observability

### 11.1 Initial policy values

These are conservative v1 defaults, configurable centrally. Measure with load tests, provider quotas and actual usage before widening. Do not treat them as permanent business prices. Limits apply uniformly across UI, REST and MCP.

| Limit | Starting value |
| --- | --- |
| Verified accounts / hosted names | 1,000 active accounts initial admission cap. Increase only after measured free-tier budget |
| Handles | 1 per verified account |
| CV drafts | 1 per account, max 250 KiB serialized. Independent current publication |
| Images | 1 MiB processed image, 10 MiB account allowance, global 8 GiB live persistent app-data ceiling |
| External DNS | up to 150 user-managed records or lower available capacity. Max 3 per handle |
| Email forwarding | up to 150 rules and destinations or lower actual capacity. 1 alias/destination per account |
| Webmail storage | 100 messages or 5 MiB/account, up to 90 days. Max 64 KiB text, 2 MiB raw ingest. No retained attachments |
| Webmail sending | 5/day and 30/month per mailbox. 80/day and 2,400/month global or lower actual provider allowance |
| Signup/claim | e.g. 5 signup attempts/IP/hour. 20 availability checks/minute. 5 claim attempts/account/hour |
| Account email | 90 per UTC day and 2,700 per rolling 31 days. Reserve 30% for recovery. Enforce address and peer cooldowns. |
| Auth | limit hashing/login attempts per principal and IP. Exponential backoff, no global lockout that enables easy denial |
| CV writes | 30 saves/minute/account, debounce editor. 250 KiB JSON |
| MCP | e.g. 30 tool calls/minute/token and user. Tight tool-specific limits |
| Provider jobs | one in-flight mutation per resource, bounded retry/backoff. Queue cap and monitoring |
| Backups | encrypted retained objects <= 18 GiB and under provider quota. Local separate recovery copy |

Capacity checks must be atomic for global durable quotas and account-level ownership. In-memory rate limiter is acceptable initially for burst control on single instance. Persistent quotas remain authoritative. Enforce configured limits at Spring service, reverse proxy and provider adapter as appropriate. Add limits for external provider calls and SSR. Use honest capacity-full messaging, pause new admissions when a quota would be exceeded and explain the limit. No CAPTCHA subscription. Optionally use free abuse-prevention provider or challenge only after privacy/availability review.

### 11.2 Privacy and content

Store only essential identity, CV, ownership and operational data. Keep login addresses, forwarding destinations and mailbox content private, no tracking of users or recruiter traffic, no selling user data. Webmail text is private, with explicit storage/retention and forwarding disclosure. Log minimal safe events. Default public visibility off, fields selected by user. A simple privacy notice before first publish explains internet availability, indexing, third-party hosts, routing provider and how delete/unpublish works. Provide structured export and account deletion. Delete/revoke public content, access tokens/sessions and provider DNS/alias immediately or via confirmed asynchronous cleanup. Quarantine until external deletion verified. Explain that prior public downloads/search caches are outside the operator's control. Backups expire on a bounded schedule (e.g. max 30 days, shorter with limits). Restore procedures must reapply pending deletions and suspensions. Keep security/audit events about resource IDs up to 90 days by default, minimize personal fields and prune. Keep legal/operational obligations distinct from source code license. Publish actual service terms and privacy policy reviewed for intended jurisdiction before opening registration. Prepare the final public policies before opening registration.

### 11.3 Abuse prevention and moderation

Automatic claim does not mean moderation-free. Prohibit impersonation, phishing, malware, spam, harassment and abusive use of shared domain/reputation through clear terms. Reserve protected names, validate input, apply quotas, require verified account and monitor abnormal claim/DNS/email behavior. Public CV includes accessible report mechanism. External domains can point to content outside hosting control. Suspend by disabling managed DNS/email and blocking own wildcard publication. Report queue for admins, documented reason and audit, restore only after review. Admins cannot casually inspect private CV content or private mail. Moderate sending through rate, suppression and complaint state, with a narrowly documented incident process. Emergency feature flags disable signup/external DNS/alias/MCP write without breaking existing owner access or public safe profiles. Do not expose administrative endpoints on wildcard hosts.

### 11.4 Security and monitoring baseline

- HTTPS with origin verification. Trust only configured reverse proxy, validate Host against apex/exact one-label host. Disallow wildcard admin access, open redirects, user-selected server fetches and raw HTML. Use CSP, no-sniff, frame restrictions where appropriate, Referrer-Policy, safe HSTS settings (do not enable includeSubDomains/preload until external TLS implications verified). Avoid permissive universal CORS.
- Nginx body limits and timeouts, Spring validation and DB timeouts, bounded pools and threads, SSR memory/requests. No internet-facing Postgres, admin metrics or debug endpoint. Protect provider keys at filesystem permissions. Rotate them. Redact accidental secrets. No production data in CI/dev.
- Spring Actuator health/readiness. Private metrics/logs for request latency/errors, rejected claims, provider queue age/failures, active quotas, backup success, DB/disk-memory pressure, mail consumption. Structured logs with timestamps, correlation IDs and safe codes. Set log rotation and retention (e.g. 14 days). Avoid full request bodies, authorization headers, email/CV content and query tokens.
- Manage dependencies, pins, security updates, image scans and secret scanning. Review critical advisories before release. Keep third-party licensing accounted for and credit bundled assets. Document incidents and fixes without leaking private details.
- Use OWASP references listed in operations guide for implementation. Apply concrete security tests from section 12.

## 12. Acceptance criteria

Every milestone has tests and a runnable deliverable. Unit tests prove validation and service decisions. Integration tests use real PostgreSQL via Testcontainers to prove migrations, transactions, uniqueness, ownership and concurrency. Fake DNS/mail adapters simulate timeouts, duplicates, propagation delay, quota failures and recovery deterministically. Angular tests verify typed form/editor behavior. Playwright covers full user journeys with seeded synthetic users and local mail capture. Use production-realistic container build (ARM64 smoke on deployment target) and security regression checks. No tests access real users or consume live provider quotas by default.

| ID | Scenario | Required result |
| --- | --- | --- |
| C01 | Start fresh with documented local setup | Application boots cleanly, Flyway creates schema once, health passes. UI and API run together. |
| C02 | Rebrand from project.env alone | Verify derived local and production hosts, public config, title/footer, logo or text fallback, appearance modes, author/source links, DNS names, alias, MCP and canonical links. Invalid domain, asset or mode fails startup. No private settings leak. LICENSE remains intact. |
| C03 | GitHub, Google and email signup paths | Verified identity maps to one account. Provider token checks, state, nonce/callback validation. Collisions require deliberate linking. Email password login blocked until confirmation. Expired/replayed token rejected. |
| C04 | Password reset and logout | Generic reset response, one-use expiring token, credential updates revoke old sessions/grants. No leaked token or plaintext. |
| C05 | Handle validation and race | Reject mixed invalid/reserved labels, duplicate case, second handle. Fifty concurrent creates for same normalized available name produce exactly one owner, no orphaned records. |
| C06 | Real wildcard routing | Valid hosted name reaches own public page, unknown host returns 404. Unpublished own name reveals no draft. Apex has dashboard/API. Attacker-supplied forwarded host and multi-label wildcard rejected. |
| C07 | CV editor | Add/remove/reorder sections, all four themes, immediate left preview, mobile switch, autosave, malformed/oversized rejection. PDF includes expected text, layout and theme, selectable text and correct page breaks. |
| C08 | Draft/public isolation | User A cannot read or update B's draft, assets, DNS or alias through API/MCP. Publishing A snapshot does not expose A's unapproved fields or any subsequent autosave. Unpublish removes public availability/cached content. |
| C09 | Concurrent editing | Two tabs plus MCP attempt write with same revision. Stale updates receive conflict and latest revision, no silent data loss. |
| C10 | External DNS | Validate exact owner label and target, quota reserve, durable enqueue, create, status update, replace, switch back and delete. Simulate API timeout after successful create, provider duplicate, partial failure and restart. No unauthorized record or duplicate mutation. Actual test record removed afterward. Switching back to hosted keeps the draft private until the next explicit publication. |
| C11 | Inbox and forwarding | Verify that release of an activated mail name prevents another user from claiming it even after 30 days. Destination verified, no duplicate rules, quota cap prevents overflow. Real controlled message appears in correct private inbox and forwards to the verified destination. Repeated ingestion with the same event ID produces one inbox entry. Distinct messages with missing Message-ID are preserved. Forwarding outcome may be uncertain after an ambiguous provider failure. HTML/attachments treated safely. Storage-full still forwards when verified. Disabled alias cannot receive. No catch-all. |
| C12 | Email security/quota | Verification/reset cannot be abused to exceed daily/monthly caps or exhaust reset reserve. Failure is honest. No secret/token in logs. |
| C13 | MCP authorization | Official Inspector connects. Invalid/missing/expired/wrong-audience token rejected. Read-only grant cannot mutate. Scoped write edits only owner draft. Sensitive action confirmation and expiry. Revoke grants. Verify at least one actual supported target client before advertised launch. |
| C14 | Host/session security | Test CSRF from sibling subdomain, spoofed forwarded Host, CORS, cookie prefix/flags, redirect injection, public endpoint access, rate limits and roles. |
| C15 | Malicious input | XSS strings rendered inert, disallowed URL schemes rejected, encoded/path traversal filenames rejected, image size/excessive dimensions blocked, no arbitrary remote fetch, SQL/JPA safe parameters. |
| C16 | Moderation and deletion | Admin only suspend/restore, report accepted and rate-limited, public content and provider mappings disabled with audited reason, pending cleanup prevents handle recycling, export/delete works. Verify backups retain no resurrected deleted/suspended resources after reconciliation. |
| C17 | Free-tier constraints | Configured storage, record, user/daily mail and job quotas refuse additional work without charge. Load test within VM limits (see operations guide). Provider failure does not block safe hosted claims and CV editing. |
| C18 | Deploy/recover | Rebuild on clean host from code + secrets + backup. Restore DB/media and test representative profile, auth, DNS/alias inventory and OAuth grant handling. Restart and rerun migration safely. |
| C19 | Accessibility and quality | Test keyboard and mobile paths, semantic labels, focus, contrast in light/dark/system, reduced motion and solid glass fallbacks. Check clear errors and opaque printing. Lint/format/build/tests pass, no placeholder prod behavior, comments/docstrings explain nontrivial design. |
| C20 | Website sending | Compose/reply from owned alias queues one message. Actual controlled recipient receives it through approved TLS relay, SPF/DKIM/DMARC verified. Cross-owner reads, spoofed From, CRLF, bulk, replay, quota, abuse/suppression, ambiguous submit and revoke tests pass. No public SMTP/IMAP. If blocked by provider, report send unavailable and the exact remaining launch dependency. |

Test observable HTTP behavior and stable API error codes. Include duplicate, invalid, permission denied, concurrency, provider failures, quota exhaustion, restart and migration paths. A public release cannot rely on mocks for external provider integrations. Fake tests are required for deterministic CI plus a small controlled real smoke test after operator config. Do not run production provider tests during anonymous PRs.

## 13. Delivery plan

Follow the table from top to bottom. Task numbers match the [roadmap](ROADMAP.md) and remain stable across scheduling changes. Build the CV editor and publishing last. Reserve the final checks for the complete system. Each phase has a demo and tests. Keep local evidence separate from live checks and continue independent work while credentials are unavailable.

| Phase | Implementation | Demonstration / exit |
| --- | --- | --- |
| 0 — foundation | Use the existing local repository or initialize it if absent, pin backend/frontend versions, project metadata config, Nginx/Compose local environment, PostgreSQL/Flyway, basic UI design tokens, CI, test tooling | One local command boots. Health, base-domain rebrand smoke, checks pass. C01–C02 foundation. |
| 1 — identity | GitHub/Google/email login, verification/reset, session/security, account linking, settings and dev mail | Three login paths with test providers, password security, privacy/session tests. C03–C04. |
| 2 — claims | Validation, reserved names, unique transaction and concurrency, wildcard routing, dashboard and status | Two users race for name. One wins. Valid host/unknown host behavior. C05–C06. |
| 5 — external DNS | Provider adapters, record validation, quota reservation, reconciliation, status and switching | Recover from a lost provider response and return to neutral hosting. Add publication withdrawal in 4.2. C10, C17. |
| 6 — webmail | Verify destination, inbound Worker and MIME ingest, private Inbox/Sent/Compose, status and retention, outgoing OCI adapter, quota/release/moderation | Controlled inbound copy + forwarding, outbound from owned alias, no unverified destination or shared credentials. C11–C12, C20. |
| 7 — MCP | OAuth discovery, consent, protected account, handle and DNS tools, confirmation and revocation | Test authorized and denied operations through the Inspector. Expose only operations backed by tested services. C13. |
| 8.1–8.5 — operations | Moderation, export/deletion, metrics, emergency controls, backups, deployment and recovery rehearsals | Restore current services and replay deletions safely. Extend to CV data in Phases 3 and 4. C16–C18. |
| 3 — CV editor | Typed schema, form, autosave, themes, shared renderer, safe images, PDF, MCP draft and theme tools | Print a sample CV and test concurrent browser and MCP edits. C07, C09, C13, C15. |
| 4 — publishing | Snapshot, SSR, privacy, reports, DNS withdrawal and MCP publication confirmation | Verify public isolation, explicit publication and safe removal across DNS, moderation, export and deletion. C08, C10, C13, C14. |
| 8.6–8.13 — release verification | Full acceptance suite, owner setup, live smoke tests, restore drill and launch review | Review C01–C20 and the operations release gate. Owner authorizes external actions and launch. |

Do not jump to advanced distributed infrastructure to demonstrate complexity. Implement correctness, testing and measured resource management in the actual platform. Keep one modular monolith and evolve only with verified product needs. When a provider or account credential is missing, finish the fake adapter and local tests, document the exact required setup and leave the real feature flagged until the actual smoke test. The application can be demonstrated locally without purchased infrastructure or live provider credentials.

## 14. Maintainer and contributor release expectations

The source is openly reusable under [MIT](../LICENSE). Keep copyright/permission text in substantial copies. The project name/author attribution displayed by the app is sourced from [project metadata](../config/project.env). Historical license notices are preserved. This permission applies to the project source and docs. Users retain their own CV and message content rights. No automatic claim of trademark rights or requirement that forks use the same domain/brand.

The public repo must include README with a concise install, features, screenshot based on real implementation, stack/version notes, contribution and security-reporting routes. No invented claims that it is live or deployed. Include documented environment variable schema, example local setup credentials only, license and third-party notices if needed, migrations, tests and reproducible builds. Use public GitHub Actions standard runners where possible. PR checks should require build, lint and tests. Maintainers review security-sensitive auth, data access, DNS and email changes. A first release requires the owner to review the actual UI and service policy, confirm available free services and approve connecting live credentials/DNS. Keep a small issue tracker for real defects and planned changes. Implementation summaries should state what changed, how tested, failed or skipped checks, known limitations and next dependency. No unrelated career discussion in repository docs.
