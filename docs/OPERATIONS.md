# Deployment, operations and recovery

The [native local preview](#24-native-development-and-tests) is available. GitHub Actions verified the [Compose path](#23-local-compose) on Ubuntu through Phase 1. Production provisioning, release and recovery remain plans. No production resources have been provisioned. See [the work record](README.md#work-record), [the specification](PROJECT.md), [repository instructions](../AGENTS.md) and [contributor guide](../README.md).

## 1. Free-tier deployment contract

Use a single Ubuntu ARM64 compute instance, Docker Compose, Nginx, Spring Boot, Angular build and public server renderer, PostgreSQL, persistent media/mail data, Cloudflare DNS/TLS/Email Routing with one small Worker, and encrypted OCI Object Storage backups. Resend sends account verification/reset messages. OCI Email Delivery is the initial candidate for private one-to-one webmail sending, gated on current free entitlement, policy compliance, domain approval and real smoke test. End users do not need to buy an AI API. All operational services must remain on free plans. Domain registration/renewal is the only accepted recurring cost. No billing upgrade or resource overage without explicit owner decision.

Provider terms checked December 25, 2026. Recheck the actual signed-in account and official terms before provisioning and periodically. These are external quotas and may change. Do not simulate workload to bypass inactivity recovery policy. Free capacity is finite. Keep admission and provider jobs bounded.

| Service / documented allowance | Initial allocation and rule |
| --- | --- |
| OCI Ampere A1 Always Free | 1,500 OCPU-hours and 9,000 GB-hours monthly (equivalent 2 OCPUs, 12 GB RAM). One VM in home region, ARM64 base images. Availability and eligibility must be verified in console. |
| OCI block volumes | 200 GB total Always Free in home region, max five free volume backups. Start 50 GB boot and optional 50 GB data volume. Keep live persistent application data (incl. mail) <= 8 GiB. |
| OCI Object Storage | Free-only accounts have 20 GB combined and 50,000 API requests/month. Trial/paid tiers have separate class allowances. Use standard private bucket only within actual free quota. Budget backup retention <= 18 GiB free-only. If trial's Standard tier allowance is 10 GB, use <= 8 GiB. |
| OCI transfer | 10 TB outbound/month documented. Monitor actual usage. No paid CDN or load balancer. |
| Cloudflare Free DNS/TLS | New zones since 2024-09-01 allow 200 records. Use root, wildcard and necessary mail/DKIM records, keep 25+ reserved headroom and enforce app record cap <= 150 or actual lower. Universal TLS covers apex and first-level wildcard in full setup. |
| Cloudflare Email Routing | 200 rules per domain and 200 verified destinations per account. App caps <= 150 each or lower available with headroom. One alias per account. Inbound originals forward only to verified destinations. |
| Cloudflare Workers Free | Account 100,000 requests/day documented. CPU/memory limits also apply to incoming email processing. Use one bounded Worker, monitor quotas and keep route creation disabled if integration cannot run safely within actual allowance. |
| Resend Free auth email | [Published limits](https://resend.com/docs/knowledge-base/account-quotas-and-limits) of 100 emails per UTC day and 3,000 per month. Cap the app at 90 per UTC day and 2,700 over 31 days, reserving 30% for recovery. Check shared usage and disable paid overages. Account email only. |
| OCI Email Delivery Always Free | 3,000 sends/month documented. Account daily/rate/approved-domain limits vary. Webmail cap 80/day, 2,400/month or lower actual, 5/day and 30/month per mailbox. Separate auth-email budget. Use only allowed one-to-one correspondence, enforce suppression and quotas. |
| GitHub Actions | Standard GitHub-hosted runners free for public repo. Private repo has quota. Use standard CPU runners and bounded artifacts/log retention. No paid larger runners, cache/storage overages or paid build services. |

Oracle may reclaim idle compute and free accounts have no uptime promise. Resource availability can prevent allocating A1 in a region. Stay in the home region and use eligible labels. If capacity is unavailable, finish and test locally, wait/retry in allowed free location or use a user's own existing Linux server with the same Compose stack. Never silently switch to a paid service. The zero-cost target assumes bounded usage and depends on continued provider availability. Initial registration admission cap 1,000 accounts. Adjust only based on measured data size, mail/record limits, load and disk capacity.

## 2. Local environment and configuration

For repeatable commands on the prepared Windows computer, open the [build and learning guide](BUILD.md). The following sections also cover a fresh checkout and an optional container environment.

### 2.1 Install prerequisites

Start with Git, Java 21 and the Node.js and npm versions selected in Phase 0. Verify the [stack](PROJECT.md#21-stack) before installation. The Maven Wrapper and Angular workspace pin build tools. Install frontend dependencies with `npm ci` using the committed lockfile. No live account, API keys or payment details are needed locally.

**When containers matter** — Git, a basic Spring context and frontend work can run directly on the computer. At checkpoint 0.4, [Testcontainers](https://java.testcontainers.org/supported_docker_environment/) needs a Docker-compatible runtime to test migrations and concurrency on real, isolated PostgreSQL. [Compose](https://docs.docker.com/compose/) lets the team start the same services, private network and storage together for development, CI and recovery. It uses the host's memory, CPU and disk. A manual installation would require maintaining those dependencies and an equivalent test setup ourselves.

Use [Docker Engine](https://docs.docker.com/engine/) with the Compose plugin on Linux. On Windows, [Docker Desktop's license](https://docs.docker.com/subscription-billing/desktop-license/) covers personal, educational and noncommercial open-source use at no charge. Verify eligibility when setting up the machine. No paid Docker hosting service is part of this plan. Keep the server within verified provider limits. Use simulated DNS, mail and authentication providers, synthetic users and local mail capture in development. Disable test identities in production.

### 2.2 Public metadata and secret configuration

Each file uses `KEY=value` syntax. Its role determines who should have access and how the deployment passes values to each process. A filename provides no encryption. Local development has one shared public file and two ignored files.

| File | What belongs here | Visibility |
| --- | --- | --- |
| [config/project.env](../config/project.env) | Domain, brand, optional logo, display defaults, attribution and repository. See [the public configuration contract](PROJECT.md#24-one-source-of-truth). | Shared with contributors. The website receives a curated API response. |
| `.env.local` from [.env.example](../.env.example) | Local process mode, database location and username, disabled integration switches. | Machine-local settings. Keep server configuration out of the browser. |
| `.env.secrets` from [.env.secrets.example](../.env.secrets.example) | Credentials. The only active example is a disposable database password. | Private to the services that need a particular value. Never commit real credentials. |

The two examples help contributors recreate local files. Only the copies participate in local startup. Keeping credentials separate lets someone review feature switches without opening a password file and permits stricter file permissions. Protect the private file with owner-only access. In production use restricted files outside the checkout and [per-service secret mounts](https://docs.docker.com/compose/how-tos/use-secrets/) where supported. Keep secrets out of Git, images, build arguments, logs and chat. Reject the demonstration password in production.

Run this in PowerShell from the repository root. The two guards preserve existing edits. No services start and no system settings change.

```powershell
if (-not (Test-Path -LiteralPath .env.local)) {
    Copy-Item -LiteralPath .env.example -Destination .env.local
}
if (-not (Test-Path -LiteralPath .env.secrets)) {
    Copy-Item -LiteralPath .env.secrets.example -Destination .env.secrets
}
```

**Local domain** — The launcher resolves `BASE_DOMAIN` once using `APP_ENV`. In local mode the final label becomes `test`, for example `madethis.test`. All services consume the same result. Use the loopback addresses below without changing system DNS. Local tests must use a local resolver, explicit hosts entries or Playwright host rules. A hosts file needs each test name listed individually. Keep local HTTP and test identities restricted to local mode. Run the [native wildcard check](BUILD.md#native-wildcard-check) to exercise the generated gateway and hostile-host cases without changing public DNS.

**Brand assets** — Add an approved transparent SVG or PNG to `config/branding/` and set `BRAND_LOGO` to its filename. Leave it blank for a text-only brand. Ship the approved file with the deployment's public settings and include it in backup and restore checks. Use `COLOR_MODE` and `GLASS_MODE` for site display defaults. Changing appearance alone requires no DNS changes.

**Startup checks** — [The launcher](../infra/scripts/local.mjs) uses Node's dotenv parser, checks key ownership and shell conflicts, disables live integrations and resolves the test host. Spring checks the effective domain, logo filename and appearance modes before accepting requests. Compose passes explicit variables to each service. Only public fields from the API reach the browser. The table includes planned integrations. Enable them only as their adapters and tests arrive. The local allowlist currently rejects extra credentials.

| Variable / group | Description |
| --- | --- |
| PROJECT_CONFIG_FILE | Deployment/public config file chosen by scripts. Default config/project.env. One active file |
| APP_ENV | local or production. Feature guards and secure cookie logic |
| DB_URL, DB_USER, DB_PASSWORD | Internal PostgreSQL connection. App least privilege |
| SESSION_SECRET / signing key file | Stable session and OAuth signing material where needed. Rotate carefully |
| GITHUB_CLIENT_ID, GITHUB_CLIENT_SECRET | GitHub OAuth application |
| GOOGLE_CLIENT_ID, GOOGLE_CLIENT_SECRET | Google OAuth client |
| OAUTH_ISSUER_KEY_FILE | Protected RSA private JWK with a stable embedded `kid` and at least 2048 bits |
| MCP_CLIENT_ID, MCP_REDIRECT_URI, MCP_CLIENT_SECRET_HASH | One client, exact HTTPS callback without query or fragment and a protected Spring `{bcrypt}` hash |
| CLOUDFLARE_ZONE_ID, CLOUDFLARE_ACCOUNT_ID | Operational provider IDs, may change with domain |
| CF_DNS_TOKEN | Zone-scoped DNS edit/read only |
| CF_EMAIL_ROUTING_TOKEN | Minimum required sender/destination/routing scopes, possibly account scope for verified destinations |
| MAIL_WORKER_SHARED_SECRET | Dedicated high entropy secret in Worker secret store and backend. Rotate separately |
| RESEND_API_KEY | Restricted account-notification sending. Not for personal messages |
| ACCOUNT_MAIL_ENABLED | Production-only switch, off when missing. Only the exact value `true` with a nonblank key enables the adapter. Keep both settings out of local files. |
| OCI_SMTP_HOST, OCI_SMTP_PORT, OCI_SMTP_USERNAME, OCI_SMTP_PASSWORD | Verified regional TLS submission endpoint and dedicated operator credential for webmail only |
| OCI_BACKUP_* | Scoped object storage credential/namespace/bucket for backup job |
| BACKUP_ENCRYPTION_PUBLIC_KEY / restore key | Backup encryption key. Restore private key held separately encrypted/off VM |
| Admin setup | A private operator transaction uses a verified UUID and explicit grant or revoke action. See [admin setup](OPERATIONS-LAB.md#81-review-reported-handles). No HTTP role assignment or default password. |
| DNS_ENABLED, EMAIL_ROUTING_ENABLED, WEBMAIL_SEND_ENABLED, MCP_ENABLED | Feature guards. Prod enabled only after real smoke |
| SIGNUP_ENABLED, PUBLIC_PUBLISH_ENABLED | Emergency admission/public mutation switches |
| INGRESS_BODY_LIMIT, cap/rate settings | Central per-deployment policy config defaults defined in specification |

Variable names may be refined during implementation but should remain short and documented. No independent configurable canonical URLs duplicating BASE_DOMAIN. For local OAuth/SSR/E2E port, use a clearly dev-only origin override validated at startup. In development provide sample safe defaults, e.g. local DB fake credentials in ignored config. Production must fail fast for missing required credentials or disable only dependent feature with explicit health/status. The owner enters secrets directly in deployment environment.

### 2.3 Local Compose

Run these commands at the repository root with Node 24.15+ in the 24.x line and a Docker engine with Compose v2. This installation is for synthetic local data. The [verified workflow](BUILD.md#checking-the-github-run) starts the stack from a clean checkout and checks it through Nginx. A separate restart and outage exercise is still open for the containerized database.

```powershell
node infra/scripts/local.mjs check
node infra/scripts/local.mjs up
node infra/scripts/local.mjs ps
```

`check` validates the settings and Compose definition quietly. `up` builds images, starts services and waits for readiness. `ps` lists service state. Open [the local gateway](http://127.0.0.1:8080/) once all four services are healthy. Stop with `node infra/scripts/local.mjs down`. Named volumes persist. Do not pass volume removal options to recover from a failed start.

A configuration error names a missing or conflicting key. Correct the selected settings or remove a conflicting variable from the current shell. Keep the launcher in the path so the proxy and backend receive the same derived domain. PostgreSQL and Spring have no published ports. Use the browser-facing gateway for smoke tests. The local database role initializes a disposable cluster. Production requires separate migration and runtime permissions.

### 2.4 Native development and tests

The following route was exercised on Windows with Java 21, Node 24 and an isolated PostgreSQL 18 instance. Use a dedicated development cluster listening only on `127.0.0.1:55438` with password authentication. Provision `madethis` and `madethis_test` owned by `madethis_local` with the example database password. The role needs permission to create a schema in both databases. Keep existing application databases separate. The native launcher replaces the Compose service address with loopback. No real providers are needed.

**Terminal 1** — From the repository root, use the explicit native test switch only for this isolated pair of databases.

```powershell
node --test infra/scripts/local.test.mjs
$env:USE_LOCAL_TEST_POSTGRES = 'true'
Set-Location backend
.\mvnw.cmd -B -ntp verify
Set-Location ..
node infra/scripts/local.mjs backend
```

The Node tests check file ownership and conflicts. Maven's `verify` compiles Java, runs Spring tests and packages the application. `-B` selects batch mode and `-ntp` suppresses transfer progress. The switch uses `madethis_test`. Without it the integration tests require Testcontainers. The launcher copies the JAR to an ignored runtime path because Windows locks a running JAR. Rebuild at any time and restart the backend to load changes. The app uses `madethis`. The private [readiness endpoint](http://127.0.0.1:8081/actuator/health/readiness) should report `UP`. A database outage makes it return 503.

**Terminal 2** — From the repository root, install the locked packages and run the frontend checks.

```powershell
Set-Location frontend
npm.cmd ci
npm.cmd run format:check
npm.cmd run lint
npm.cmd run test:ci
npm.cmd run build
$env:EDGE_BROWSER = 'true'
npm.cmd run e2e
npm.cmd start
```

`ci` recreates the dependency tree. Stop a running Angular development server first. Formatting, ESLint, Vitest and the production compiler check different failure paths. Playwright starts Angular if needed and checks it against Spring. The flag selects installed Edge. To use Chromium instead, leave it unset and run `npx.cmd playwright install chromium` once. For an already running Compose deployment, set `$env:TEST_GATEWAY = 'true'` before the browser suite to target port 8080.

Open [the development preview](http://127.0.0.1:4200/). Enter a sample handle and press Enter. The search should return a normalized address and current availability. Continue to claim, sign in, and use the website section of account settings. The [two-browser exercise](BUILD.md#10-phase-2-handles-lab) uses disposable synthetic accounts. A search never reserves the name. To test release, use an expendable account, complete the security check, select **Release name**, type the displayed canonical name and explicitly confirm. This immediately hides the local page. Both 30-day waits start after any [external DNS cleanup](DNS.md) finishes. A refresh preserves those deadlines. Exercise time changes only in [the isolated integration tests](../backend/src/test/java/org/madethis/platform/claim/ClaimTest.java). A 429 may mean the proxy shares the Spring search allowance across clients. Stop each foreground application with Ctrl+C. Stop the dedicated PostgreSQL instance using its own service manager. If the page shows its retry action, check the backend readiness and `GET /api/v1/config` through port 4200. Requests to the backend with arbitrary host headers are denied intentionally.

### 2.5 Local Git walkthrough

These commands document the initial work. Do not repeat initialization or commits in an existing checkout. Git reports a missing repository before the first `init`. Configure your own Git author identity privately if the two identity lookups are empty.

```powershell
git --version
git rev-parse --show-toplevel
git init -b main
git status --short --untracked-files=all
git check-ignore -v -- .env.local .env.secrets .local/
git config --get user.name
git config --get user.email
git add -- .dockerignore .env.example .env.secrets.example .gitignore AGENTS.md LICENSE README.md config/project.env docs/OPERATIONS.md docs/PROJECT.md docs/README.md docs/ROADMAP.md
git add -- .gitattributes docs/PROJECT.md docs/README.md docs/ROADMAP.md
git diff --cached --stat
git diff --cached --check
git commit -m "chore: record the project plan and local configuration baseline"
git switch -c feature/foundation
git clone --quiet --local . .local\baseline-test
```

`init -b` chooses the first branch. `status` shows each untracked file and `check-ignore -v` explains the rule shielding private paths. `add --` stages the exact paths following the separator. A staged diff shows the proposed snapshot. `--stat` summarizes the file sizes and `--check` detects whitespace problems. `commit -m` records that snapshot locally. `switch -c` creates and selects the feature branch. The local clone checks that a new contributor can recreate ignored files from the examples.

```powershell
git diff --stat
git diff --check
git ls-files --others --exclude-standard -- backend/ infra/
git add -- backend infra/scripts
git add --chmod=+x -- backend/mvnw
git add -- infra/scripts/local.mjs
git diff --cached --check
git commit -m "feat: validate public identity and check PostgreSQL readiness"
git add -- frontend
git diff --cached --stat
git add -- frontend/src/styles/theme.scss frontend/src/app/features/home/address-preview.scss
git diff --cached --check
git commit -m "feat: preview matching web and email addresses in Angular"
git add -- .github/workflows/ci.yml infra/compose.yml infra/backend.Dockerfile infra/frontend.Dockerfile infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "build: define local Compose services and CI checks"
git clone --local --quiet . .local\foundation-check
git status --short --branch
git log -4 --oneline
git diff --stat
git diff --check
git add -- README.md docs/README.md docs/PROJECT.md docs/OPERATIONS.md docs/ROADMAP.md docs/openapi.json
git diff --cached --stat
git diff --cached --check
git commit -m "docs: record the working preview and remaining container checks"
git status --short --branch
git log -5 --oneline
```

The working-tree diff covers unstaged changes. `ls-files --others --exclude-standard` lists new, non-ignored paths. The executable bit lets Linux CI run the wrapper. Inspect the index again after any last edit. To unstage a mistakenly added file after the baseline, use `git restore --staged -- path/to/file`. This leaves the working copy intact. Check branch status and the short commit log. None of these steps publishes a branch.

### 2.6 Reproduce the account storage checks

Use the isolated development cluster from [section 2.4](#24-native-development-and-tests). From the repository root, run the following in PowerShell. Add `-o` after `mvnw.cmd` to reuse the local Maven cache after a successful online build.

```powershell
$env:USE_LOCAL_TEST_POSTGRES = 'true'
Set-Location backend
.\mvnw.cmd -B -ntp verify
Set-Location ..
```

The original identity checkpoint used V5. The current application applies migrations through V26 to an empty database. Leave applied migration files unchanged. Make future schema changes in a higher version. The [identity integration tests](../backend/src/test/java/org/madethis/platform/auth/IdentityStorageTest.java) arrange independent synthetic users in `madethis_test`, release two real transactions together and assert a single winner. The tests commit and remove only their own fixture IDs. Keep at least two database connections available for the barrier.

For the default Testcontainers path, use a shell without `USE_LOCAL_TEST_POSTGRES` and a running Docker engine. Never point either suite at production. In production, the migration owner must be separate from the runtime login. Restrict `platform.user_roles` to reads for the runtime login and keep grant writes with the operator bootstrap. The local database owner can manage the disposable fixtures, so production grants still require a deployment check.

### 2.7 Browser session checks

Run [the backend and browser suites](BUILD.md#3-database-and-backend) after a security change. The preview loads without a session cookie. Tests request a token and verify a protected logout on the same host. Use a consistent host and port for both requests. A browser tab on `localhost` and a tab on `127.0.0.1` have distinct origins. A 403 can indicate a missing or stale proof, a different origin or a rejected host. A 429 indicates the [session budget](PROJECT.md#33-browser-boundary-implemented-in-12). Avoid logging request headers and never copy a real token or cookie into an issue.

Local Tomcat sessions disappear when the backend stops. An old grant alone cannot restore a session. An inactive device may remain visible until its 30-minute idle deadline. Rotation is tested locally. Confirm real TLS cookie delivery and proxy client-address handling at release. Never publish port 8081 to bypass a gateway restriction.

### 2.8 Account mail checks

The [build guide](BUILD.md#account-mail-checks) covers the dedicated test database and native inbox. Use synthetic data only. The account mail tests require an empty attempt table in the isolated test database and exclusive use of that fixture during the suite. If a previous run crashed, inspect the test database name and contents before recreating any disposable fixtures. Keep the development and production histories intact.

The native inbox requires direct loopback, the exact backend host and an explicit preview header. Anyone with local process access can request it. Use only on a trusted development machine. Keep port 8081 private and never forward `/dev/mail` from a proxy. At most twenty previews are available for thirty minutes. Reads and writes prune expired entries. Restart the Java process to discard all previews immediately. The separate test process has its own queue. The registration screen now queues local verification. There is no public send endpoint. See the [identity exercises](IDENTITY.md).

Use the [budget rules](PROJECT.md#71-transactional-account-email) to diagnose pauses. A reservation left at `RESERVED` after a crash stays charged. `CAPTURED` indicates local capture. `ACCEPTED` means the provider accepted the request. `REJECTED` indicates refusal. `THROTTLED` blocks new reservations until the persisted deadline. Treat `UNKNOWN` as potentially submitted. Never automatically replay an uncertain attempt or log provider bodies, recipients, credentials or links. The next reservation prunes expired budget rows.

## 3. Production provisioning

The operator needs registrar access, eligible home-region capacity in a verified Oracle account, Cloudflare Free, a GitHub source repository, both OAuth registrations, a verified Resend domain and regional OCI Email Delivery access for live sending. No production actions are authorized by this document.

### Hosting decision for this installation

**Keep the registration at Ola.cv.** The owner controls the existing name. [Ola.cv explains nameserver changes](https://www.ola.cv/post/change-nameservers-cv) and warns that redirects and records managed there stop working after delegation. Export the full zone, redirects, mail records and DNSSEC state before a change. Recreate the required behavior in the destination, check DNSSEC and rollback steps with the registrar, then follow [Cloudflare's full setup](https://developers.cloudflare.com/dns/zone-setups/full-setup/setup/) only once the origin, records, certificates and owner approval are ready. A registrar transfer is unnecessary. Keep the domain in [project.env](../config/project.env) as the only configured source. Use its derived test suffix for rehearsals.

**Plan A is Oracle Cloud.** First confirm available Always Free capacity in the home region, storage, backup headroom, outbound network access and a sustainable spend limit. [Oracle's resource guide](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm) describes the possibility of capacity shortages. Confirm these on the actual account before provisioning. The four images target Linux ARM64. Retain both data volumes. The first release profile runs with provider integrations and scheduling closed. Keep external traffic off during the restore and rollback exercises.

**If capacity is unavailable**, use an existing compatible private ARM64 host if it meets the same storage, network, backup and cost constraints, or wait for free capacity. [Vercel documents temporary instance storage](https://vercel.com/kb/guide/docker-on-vercel-vs-render). A Vercel frontend would still need an independently operated backend, durable PostgreSQL and photos, background work and host routing. Splitting the stack would require separate design and security review. Keep this release together.

### 3.1 Server

1. Create one Always Free eligible Ubuntu ARM64 VM (2 OCPUs, 12 GB RAM if available), 50 GB boot, optionally another 50 GB eligible data volume within combined 200 GB. Use persistent mounted data path, clean OS and nonroot deployment account. Enable SSH key login, restrict network to operator IP or bastion. Disable password/root login where appropriate after access verified.
2. Allow origin HTTPS from Cloudflare IP ranges and restrict SSH to controlled operator sources in both the host firewall and the OCI network policy. Avoid public HTTP except if needed for managed redirect/ACME. Never expose Postgres, Spring direct port, SSR, mail capture, Actuator metrics, Worker internal services or local file share. Keep TLS/proxy configuration compatible with Cloudflare full strict mode. Restrict outbound where feasible. App needs provider APIs, OAuth, package/backup endpoints and OCI SMTP submission TLS. No inbound SMTP/IMAP ports required. OCI direct outbound TCP/25 blocked by default.
3. Install supported Docker Engine/Compose, OS patches, needed runtime packages. Pull/build pinned ARM64 images, confirm platform and free disk. Use nonroot service processes, read-only root filesystem where feasible, specific writable volumes. Avoid privileged containers, host Docker socket in app, or exposing secrets in image. Backup persistent DB/media/mail and encryption keys separately.
4. Configure logs with bounded rotation. Start with 1.5–2 GiB for the backend including a 768 MiB–1 GiB JVM heap, 512 MiB–1 GiB for Angular SSR, 2 GiB for PostgreSQL with 10–15 application connections and 128–256 MiB for Nginx. Tune these budgets after measuring load. Leave memory for kernel cache, Argon2 login bursts, mail parsing and maintenance. Set container restart policies and healthchecks, DB volume permissions and graceful stop. Use minimal scheduled jobs with bounded concurrency.
5. Enable periodic updates and controlled maintenance windows. Keep deployment via Git revision and Compose scripts, no mutable manual application edits. Verify billing/free resource label, limits, actual object storage and public network cost before any live user.

### 3.2 Nginx and Cloudflare DNS/TLS

Move authoritative nameservers to Cloudflare via registrar only after owner approval, existing-record inventory and backup. Use full setup (authoritative DNS). Do not overwrite MX or existing user records blindly. Root and first-level wildcard point to same origin, proxied. Disable default unrestricted virtual host or return safe error. Nginx template uses selected metadata, escaped safely. Root routes only app static UI/API/auth/MCP and dedicated protection for mail resolve, ingest and forwarding-status ingress. Wildcard routes only public CV/assets/report path. Spring separately verifies exact allowed host semantics. Parse and validate host using config, check trusted proxy headers and reject nested labels/malformed suffix. Never route private `/api/v1/me`, admin, token or auth endpoints on wildcard hosts. SSR can only read published data using fixed internal API URL.

| Logical DNS entry | Setup |
| --- | --- |
| root `@` | Proxied A/AAAA to public origin (only actual IP family) |
| wildcard `*` | Proxied A/AAAA to same origin, no record per hosted CV |
| explicit system names | Only required names, reserve centrally |
| external handle `<handle>` | App-managed specific DNS-only A/AAAA or CNAME. Explicit record overrides wildcard |
| account mail sending | Provider's verified notification subdomain SPF/DKIM/return-path records |
| incoming alias mail | Cloudflare Email Routing MX and SPF/verification records at apex |
| webmail sending | OCI Email Delivery DKIM, SPF, custom return path and other required DNS |
| DMARC | One valid policy at applicable domain. Evaluate external hosting impact |

Use Cloudflare universal edge certificate for apex and first-level wildcard. Configure origin certificate covering both (Cloudflare Origin CA only when proxied, or publicly trusted DNS-01 certificate). Full (strict) validates origin. Keep certificates/keys protected, monitor renewals. External host manages the exact custom domain and HTTPS. Avoid generic SSL Flexible or certificate validation bypass. Be aware wildcard certificate covers first-level only. Do not enable HSTS includeSubDomains or preload automatically. External hosts may need separate certs. Restrict admin/API cache. Set `Cache-Control: no-store` on private responses. Public sanitized snapshot HTML can use short cache only after ensuring full canonical host key and purge on publish/unpublish/suspend. Start with no public dynamic cache. Static fingerprinted assets may use long cache.

Create least-privilege API tokens scoped to zone with required DNS and routing permissions. Use separate token for Email Routing/destination management if account-level API requires it. Keep provider signatures and secrets in server store, rotate periodically. Seed fake providers in CI, real integration feature flags only after test. Count actual provider inventory (including system MX/SPF/DKIM/Wildcard), reservations and pending jobs. Do not grant users account access or API tokens. Domain mappings managed only below reserved user's exact name.

#### External DNS operator checks

Local mode always uses [the simulator](../backend/src/main/java/org/madethis/platform/dns/LocalDnsProvider.java) with an independent [V10 table](../backend/src/main/resources/db/migration/V10__local_dns_simulator.sql). The two-second worker starts with Spring. It refreshes inventory every minute, verifies accepted changes again after ten seconds and checks stable records every fifteen minutes. A test harness sets `PLATFORM_SCHEDULE=false` to drive DNS and mail jobs manually. `DNS_SCHEDULE=false` affects DNS alone. Leave both timers on in a normal installation.

**Production remains disabled pending the owner's live checks in Phase 8.** Keep registration closed throughout the canary.

1. Inventory and export the intended zone in Cloudflare under DNS → Records. Confirm the zone name matches the installation, including the apex and wildcard origin. Check [record limits](https://developers.cloudflare.com/dns/manage-dns-records/) and other users of the [shared API allowance](https://developers.cloudflare.com/fundamentals/api/reference/limits/). Set server-only `DNS_ZONE_LIMIT` to the actual lower cap if below 200. This adapter supports one page up to 200 records. The app subtracts unrelated records and 25 spare places, then caps allocations at 150.
2. From the zone overview copy the Zone ID as `CF_ZONE_ID`. Follow [Cloudflare's token guide](https://developers.cloudflare.com/fundamentals/api/get-started/create-token/). In profile settings open API Tokens → Create Token → Edit zone DNS. Limit DNS read/edit to **one specific zone** and restrict source IP if stable. Set an expiry and rotation reminder. Store `CF_DNS_TOKEN` in the production server secret store only. Never place it in the project defaults, Angular, a GitHub test, a screenshot or chat.
3. Only after explicit authorization, use an isolated production configuration, empty queue and `DNS_ENABLED=true` with `APP_ENV=production`. Restart Spring and verify the zone inventory before permitting an owner-controlled disposable claim. The [adapter](../backend/src/main/java/org/madethis/platform/dns/CloudflareDnsProvider.java) calls [list](https://developers.cloudflare.com/api/resources/dns/subresources/records/methods/list/), [create](https://developers.cloudflare.com/api/resources/dns/subresources/records/methods/create/), [update](https://developers.cloudflare.com/api/resources/dns/subresources/records/methods/edit/) and [delete](https://developers.cloudflare.com/api/resources/dns/subresources/records/methods/delete/). It limits this process to 300 calls per rolling five minutes. Shared dashboard usage and other services can still cause throttling.
4. Verify the exact DNS-only entry, remote ID and management comment. Check authoritative records and HTTPS independently. Replace the destination, return to hosted and verify removal of all canary records while unrelated IDs remain untouched. Keep the test domain attached at the external host until old DNS answers expire. Confirm the neutral page before reopening registration.
5. On conflict, inspect IDs, names and management comments against the inventory export. Do not delete unfamiliar records. On partial failure retain reservations, repair credentials or capacity and retry through the dashboard. To halt writes disable the switch and restart. If access is compromised revoke the token immediately. Review outstanding jobs and actual provider state before resuming. Disabling the worker leaves existing public records intact.

### 3.3 Login and account-mail setup

Phase 1 implements local simulations. A real GitHub or Google login still requires the production adapter, registered HTTPS redirect, server-side credential injection, verified authorization code exchange with PKCE, GitHub email lookup or Google issuer and signing-key validation, and approved live tests. Never deploy the simulator as a real provider. Keep registration closed and never copy test users, local grants or fixture keys into the production database.

Create GitHub OAuth app and Google OAuth/OIDC client with trusted callback to apex, e.g. Spring Security standard `/login/oauth2/code/github` and `/login/oauth2/code/google` at derived HTTPS origin. Configure exact registered callbacks. Request only basic email/profile. GitHub callback limitations may require separate OAuth apps for dev and prod. Google consent settings and verification requirements depend on scopes/account type. Complete provider process and test with allowed accounts before opening public registration. No unverified identity gets publish/DNS/mail/MCP write access.

**Resend operator checklist** — Leave delivery disabled until the owner authorizes the live checks and signup and recovery screens are available.

1. In the dashboard check Settings → Usage, account plan, daily and monthly quotas, other senders and [team-wide rate limits](https://resend.com/docs/api-reference/rate-limit). Account for other sending and receiving activity. Keep the free plan and decline paid overages. Stop if the available allowance cannot support the configured limits.
2. In Domains add only `notify.<BASE_DOMAIN>`. Follow the [domain verification instructions](https://resend.com/docs/dashboard/domains/introduction) for the displayed SPF, DKIM and return path records. Keep the apex mail route separate. Wait for verification, check alignment and turn off click and open tracking to protect confirmation links.
3. Under API Keys create a sending-only key restricted to that verified domain. Supply `RESEND_API_KEY` through the production secret store. Only for the controlled test, set `APP_ENV=production` and `ACCOUNT_MAIL_ENABLED=true` and restart the backend with public registration closed. The sender is `accounts@notify.<BASE_DOMAIN>`. No personal webmail uses this key.
4. Use consenting operator accounts to verify both templates, sender authentication, delivery, confirmation, reset and replay rejection. Inspect only safe request IDs and results. The [sending API](https://resend.com/docs/api-reference/emails/send-email) receives a unique [idempotency key](https://resend.com/docs/dashboard/emails/idempotency-keys) per attempt. Use simulated errors for quota tests. Check the real client-address policy at the gateway before admitting users.
5. On incorrect configuration, refusal or unexpected usage, disable `ACCOUNT_MAIL_ENABLED`, restart and review provider status and quotas. Revoke a suspected exposed key. Preserve attempt history. Keep registration closed if verification cannot complete.

### 3.4 Incoming personal mail

1. Enable Cloudflare Email Routing for the selected apex after scanning existing MX records and obtaining owner approval. The provider supplies required MX and SPF records. Preserve other services' verified settings. SPF permits one record per exact name. Combine required mechanisms carefully, do not create multiple SPF TXT records for same name. Maintain a valid DMARC and DKIM policy for outbound senders. Keep system mailbox local-parts reserved.
2. Deploy the minimal Email Worker from the versioned repo under free plan. Use secret management for its dedicated backend credential. Generate the app ingress URL from selected BASE_DOMAIN in deployment scripts, no separate hardcoded URL. Worker uses fixed path and minimal streaming. No raw email logs. Configure only exact app-managed alias rules that invoke the Worker. Leave catch-all routing disabled. Actual Cloudflare destination address verification must complete before activation and forwarding.
3. Confirm protected resolve and ingest endpoints, MIME body max, authentication, exact envelope/revision matching, verified destination, idempotency and status callbacks. Forward provider-accepted oversized mail without storing a body. Avoid forwarding on stale destination resolution. Receive a controlled plain text message, confirm correct private inbox and forwarding. Test HTML/attachment handling, over-quota behavior, disabled alias, wrong token, worker retry/replay and app unavailability. Record provider behavior for overlimit/retry. Treat a confirmed invalid recipient as a permanent rejection. Let transient Worker errors propagate so the sender’s mail server has a chance to retry. Test a missing Message-ID, a repeated request and a successful ingest followed by a forwarding timeout. Alert users and disable activation during provider/system outage as needed.
4. Count actual account-wide verified destination addresses and per-domain routing rules. Preserve other systems' rules. On removal, wait for verified delete. Destination cleanup only when unreferenced across managed use. Deactivate a test mailbox, release the handle and simulate the end of the hold period. Confirm that an address ever activated for mail is retired permanently and no later account can claim its name. Preserve the retirement list through domain migrations and restore drills. Monitor Worker invocations/free limit and CPU. If it cannot process representative bounded messages safely on free plan, retain forwarding-only fallback with truthful feature flag and do not advertise complete inbox until fixed.

**Phase 6 settings.** Local mode selects an isolated SQL simulator. Keep both mail flags off in the local examples. For a later controlled test the owner must confirm a dedicated routing account or equivalent exclusive destination inventory, current usage, zone scope and free-service availability. [Cloudflare limits](https://developers.cloudflare.com/email-service/platform/limits/) apply across other users of the account. The application reserves up to 150 destinations and rules, with 25 places of headroom. Lower `MAIL_ROUTE_CAP` when other services need more room. Disable activation if Worker or routing allowances are uncertain.

In Cloudflare open Email → Email Routing for the configured zone, inventory routing rules and [destination addresses](https://developers.cloudflare.com/api/resources/email_routing/subresources/addresses/methods/list/), and leave catch-all disabled. Configure one [Worker rule](https://developers.cloudflare.com/api/resources/email_routing/subresources/rules/methods/create/) per exact recipient via the server. Use the server-only `CF_ACCOUNT_ID`, `CF_ZONE_ID`, `MAIL_WORKER_NAME` and a separate `CF_EMAIL_ROUTING_TOKEN` limited to account destination management and routing rules on this zone. Only enable `EMAIL_ROUTING_ENABLED` for an authorized production check. Never reuse a DNS token. Reconcile unknown IDs before cleanup, especially after losing an invitation response. The adapter removes only the IDs issued to this installation. Never share those destinations with another route.

### 3.5 Website outbound mail

Use OCI Email Delivery in an eligible home region with documented Always Free entitlement. Provision dedicated approved email domain and configure DKIM before approved domain sender (e.g. `@<BASE_DOMAIN>`) if supported in account. Use least-privilege service account and protected SMTP username/password. Verify SPF, DKIM, region endpoint/port, custom return path and DMARC alignment. Since the platform controls From for every authenticated active alias, approved-domain permission is held only by the service. Use sender and envelope fields safely and consistently according to provider rules. Do not expose any SMTP credential or allow arbitrary user-provided headers.

Provider submission over TLS (587 STARTTLS or 465 implicit TLS per regional docs), with certificate verification, network timeouts, quota checks and bounded retries. No direct unauthenticated TCP 25. Verify actual 3,000/month free entitlement and the account's daily and rate limits. Set lower application caps, monitor OCI limits and provider bounce/complaint state. Do not request paid overages or rotate accounts to avoid limits. Read current OCI Email Delivery terms and permitted correspondence use. Separate auth-email provider and quota. Restrict to legitimate one-to-one correspondence, no campaigns, unsolicited bulk, cold outreach, arbitrary attachments or open relay. Test from controlled real alias to a consenting test address, mail headers SPF/DKIM/DMARC alignment, reply, deletion, invalid/blocked recipient, quota, spoofed sender and duplicate request. Check delivery status semantics. Do not advertise arbitrary outbound delivery. If provider cannot be configured for this use on free plan, keep WEBMAIL_SEND_ENABLED false, document exact blockers, retain receive/forward and other core flows and inform owner before public launch. If sending is unavailable, disable the button and explain why.

The requested mail experience is webmail only. No Postfix/Dovecot/mailcow mailbox cluster, no IMAP/POP/client SMTP endpoint and no user-supplied relay credentials. Implementing those would introduce additional operational and abuse risks beyond the current project.

### 3.6 MCP authorization

The [native lab](BUILD.md#13-phase-7-mcp-lab) runs only on the exact loopback issuer. The launcher supplies `MCP_LOCAL=true` and generates ignored test keys on first start. Never set that flag outside local development. The server refuses to enable a nonlocal issuer without `MCP_ENABLED=true`. Public configuration stays in the installation file. Inject the operator settings in the table above through protected runtime configuration. No keys go in Angular, URLs, Git or logs.

Before any live trial, protect the database volume, backups and signing key. Spring JDBC stores redeemable credentials in `oauth2_authorization`. Restrict runtime database access and prevent query or header capture. Scope the operator registration to the one approved confidential client. Public clients and dynamic registration are unsupported. Require a fresh connection after changing the domain, callback, registration or signing key. Revoke outstanding grants and browser consent state before deployment changes or restoring a backup. If disabling MCP in an incident, disable the runtime flag, restart and check that discovery and tool calls fail. Review already approved DNS jobs separately. No queued change should be retried blindly.

For 8.11 record endpoint, tested client and plan, registration, approved scopes, denial results, expiry, rotation, disconnect and evidence of owner approval with synthetic data. The local lab passes a token from its own OAuth client to the Inspector. It does not test a hosted connector's own OAuth implementation.

Spring Security Authorization Server issuer derived from configured main origin, protected resource metadata and exact `/mcp` endpoint. Generate protected signing key with stable key ID and store encrypted/private backup. Configure resource server audience/issuer validation and authorization code with PKCE. Persistent registered clients/grants/consents. Validate target client registration, exact redirects, OAuth consent, token scope, resource parameter and revocation. Use official Inspector in local and controlled public smoke test. Document actual tested ChatGPT/Claude client combination, plan support, connection URL and user steps. Custom connectors and tool actions may vary by account/client. No OpenAI/Anthropic model API charge is incurred solely by exposing MCP. Do not leak auth session or provider credentials. Origin and Host validate every endpoint, especially sibling subdomains. Enable MCP only when authorized end-to-end and cross-account tests pass.

## 4. Build, CI/CD and deploy

### 4.1 CI on pushes and pull requests

The [Foundation workflow](../.github/workflows/ci.yml) runs on an isolated Ubuntu runner. After the browser checks, it records the database identifier and migration history, stops only the disposable Compose database, checks that private readiness changes from 200 to 503, restarts PostgreSQL and requires the original history and readiness 200. A passing Spring step tests the runner's Maven installation path. Compose builds the backend again inside a separate JDK image. The [builder](../infra/backend.Dockerfile) needs `unzip` so [the wrapper](../backend/mvnw) fetches the ZIP matching the [pinned checksum](../backend/.mvn/wrapper/maven-wrapper.properties). Keep the checksum enabled. See [the build guide](BUILD.md#checking-the-github-run) for verification.

- Checkout with minimal permissions, pinned actions revisions or supported fixed version, Java 21 and Maven cache, npm install using `npm ci`.
- Backend formatting/checkstyle or equivalent simple conventions, compiler checks, test and integration tests. Run real PostgreSQL container in CI. Frontend formatter/lint, strict type check, unit, production build. Build docker images with appropriate platform targets. Test actual ARM64 image on VM before release.
- Playwright headless E2E using local Compose fake services. Store only sanitized test reports and use short retention. Validate accessibility and PDF print output. Include concurrency, provider failure and mail tests. Do not require external provider credentials for public PRs. No secret access in untrusted PR jobs, no privileged self-hosted runner on production. Dependency vulnerability and secret scanning using free tooling. Check new dependency licenses. Keep CI minutes/cache/artifact use bounded.
- Tag reviewed releases. Record git commit, database migration level, image versions, test evidence, known limitations and release notes in GitHub. Use public standard runners for open-source repository. Automated deploy can be added via a protected environment and explicit owner approval/secret restrictions. Initial release uses simple reproducible deployment script.

### 4.2 Deploy expected command contract

Use an isolated release directory with the reviewed source revision. Keep the operator’s public configuration and secret file outside the checkout. Pass them to the release scripts as absolute paths. Installations may use the checked-in `config/project.env` directly when it is the selected deployment file. Verify that the Compose project name and persistent volumes stay identical across releases.

The [deployment script](../infra/scripts/deploy.sh) and its [Compose file](../infra/release.yml) prepare a **closed installation**. The gateway binds only to loopback port 8180. Registration, external changes, routing, sending, MCP and scheduled work stay paused. The containerized path still requires an owner-authorized ARM64 rehearsal at 8.7. Use the [native lab](OPERATIONS-LAB.md#85-rehearse-a-closed-release) on a development machine.

Before running either command on an approved host, complete these checks.

- Use a dedicated Linux ARM64 host, local Docker socket, Docker Compose v2, Bash, flock, GNU coreutils, Git and Node 24. Cache the exact Nginx runtime from [the Dockerfile](../infra/frontend.Dockerfile) for offline syntax validation. Check the local image architecture and reserve at least 10 GiB free on both storage paths. Budget the actual backup, build layers and temporary restores separately.
- Set `PROJECT_CONFIG_FILE` and `SECRETS_FILE` to absolute regular files. Store the latter outside the checkout, operator-owned with mode 0600. Use three independently generated 32-byte lowercase hex values named `BOOTSTRAP_PASSWORD`, `MIGRATION_PASSWORD` and `DB_PASSWORD`. Never reuse local examples. Keep these unchanged between app upgrades. Rotation is a separate database operation. The public file admits only the eight keys in [the example](../config/project.env). Supply a reviewed optional logo in `config/branding` before building.
- Set `RELEASE_STATE` to an existing private directory with mode 0700 outside the checkout. Preserve its `current.json` and `history.jsonl` with configuration and release records. Set `REVIEWED_REVISION` to the exact 40-character Git revision. Review available free capacity before setting `FREE_ALLOWANCE_REVIEW` to today's UTC date in YYYY-MM-DD format. Confirm apex and wildcard DNS and TLS ownership. Preflight resolves two IPv4 names. It cannot verify zone ownership, billing, TLS or proxy restrictions. Restrict public ingress and pause writes, then set `MAINTENANCE_CONFIRMED` to the reviewed revision.
- For an empty first installation set `INSTALL_MODE=first` and `CONFIRM_EMPTY` to the reviewed revision. Both prior state and a pre-existing named volume cause refusal. A partial first installation needs manual inspection. Never delete a volume to clear the check.
- For an upgrade use `INSTALL_MODE=upgrade`. Keep the running PostgreSQL service available. Run the **current** release's [backup and restore drill](OPERATIONS-LAB.md#84-rehearse-encrypted-recovery) in the maintenance window using its current public configuration and a private connection. Read the source from the mounted installation. Verify the snapshot on the separate recovery host. Return the resulting `verified` receipt to the matching bundle through a trusted channel. Set `BACKUP_BUNDLE` to its absolute directory and `BACKUP_SHA256` from the independent backup record. A stale receipt, wrong release, changed bytes, different schema or wrong mount stops the upgrade. Finish within one hour of the backup or repeat the drill. A domain switch also requires explicit revocation of existing grants before preflight and all [domain prerequisites](#61-prepare-before-changing-config).

Only an authorized maintenance operator runs the following commands after preparing those variables.

```bash
set -eu
: "${PROJECT_CONFIG_FILE:?Set the absolute path to the deployment metadata}"
: "${SECRETS_FILE:?Set the absolute path to the protected settings}"
./infra/scripts/deploy.sh --check
./infra/scripts/deploy.sh --apply
```

The host checks run again at apply time. The [orchestrator](../infra/scripts/deploy.mjs) uses a temporary network-isolated Nginx syntax check and quiet Compose validation. An upgrade keeps PostgreSQL in place. A first install creates the fixed external volume `madethis-release-data`. The owner command runs Flyway separately from the web process. Reusing a revision for a branding change requires the recorded image IDs. The gateway is recreated after backend readiness, then probed on loopback. The operator must keep external traffic closed throughout. Never point public traffic at this profile without completing the later release gate.

Use these acceptance criteria for the final deployment path.

1. **Check without writing.** Validate the selected release, allowed configuration sources, required secrets and feature flags. Check the free allowances, disk and DNS prerequisites. Render the intended Nginx configuration into a private staging directory and validate it. Run Compose configuration validation with `--quiet` so secrets stay hidden.
2. **Prepare the release.** Build the pinned ARM64 images or pull reviewed images. For upgrades, run the current release’s backup script and verify a restorable archive before applying migrations. Skip backup only on a confirmed empty first install. Stop on unknown database state, insufficient space or failed checks.
3. **Apply and verify.** Start dependencies and run Flyway once with a controlled migration role. The application runtime role needs only the permissions used in normal operation. Prefer backward-compatible migrations. Require readiness before switching traffic and reloading Nginx. Verify the effective domain and brand, apex, wildcard, private API, OAuth, mail and MCP feature status. Do live provider checks only with authorized test accounts.
4. **Record the result.** Record release and schema versions, previous revision, backup reference, smoke test results and rollback procedure. Exclude credentials, message content and private CVs.

### Public rendering

The browser build also creates a Node bundle under `frontend/dist/renderer`. The renderer has no public port, user session or database credentials. Its only upstream request is a bounded read of Spring's `/internal/public-cv` with the installation's validated host. Nginx forwards the wildcard root to this process and serves approved image requests through Spring. Keep both routes out of intermediary caches. Block direct public access to Spring, the renderer and the database. A renderer failure must show an unavailable site. Never fall back to a draft or an older page.

Build all four ARM64 images together. Check renderer health before gateway startup, and verify an anonymous wildcard page through the gateway after each change. A listener check alone cannot prove the private Spring route or template is healthy. Reset all upstream routes when rolling back. Rehearse deletion and recovery against the same release format before rollout.

### 4.3 Rollback

If an upgrade failed before promotion and the schema still matches `current.json`, keep maintenance active. Use the **previous** clean checkout, its recorded settings and unchanged images. Set both revision confirmations to that previous commit and keep the verified upgrade backup available. Run `./infra/scripts/deploy.sh --rollback` in upgrade mode. It checks the stored metadata fingerprint, schema, mount and image IDs, skips build and migration, starts the previous services and repeats smoke checks. This path only recovers a failed candidate. A promoted revision or changed schema needs a separately reviewed recovery. A stale backup, missing image or inconclusive smoke check means ingress must stay closed.

Before deployment capture release tag, migration version and backup ID. On backward-compatible app failure, redeploy previous known-good image/config. Do not automatically reverse a data migration. If schema incompatible, pause writes and restore verified backup into separate DB/volume, review data loss window and reconcile provider state before serving. Notify users if data changed and restore actual desired state with operator approval. Use read/write feature flags to contain incidents and preserve existing data. Do not remove persistent volumes with Compose. Re-enable admission only after smoke passes.

## 5. Backups, recovery and maintenance

### 5.1 Backup strategy

[Local rehearsal and command contract](OPERATIONS-LAB.md#84-rehearse-encrypted-recovery) use PostgreSQL custom dumps, GnuPG and separately verified recovery records. The operator must provide protected key storage, an independent trusted digest record, encrypted staging, daily scheduling and a current off-host ledger. Off-host transfers, provider billing checks and an ARM64 recovery remain release gates.

- Daily consistent `pg_dump` custom-format plus persistent processed media, mail data in DB, public config and release manifest. To ensure DB/asset consistency, freeze profile/media mutations briefly using maintenance mode or produce a documented snapshot protocol. No raw mail temporary files persisted. Include version/IDs, counts, checksum and migration version. Do not put plaintext passwords, tokens or backup private key inside the archive. Secret config and OAuth signing key backed up separately in encrypted owner-controlled storage. Use age/GPG or supported vetted encryption. Encrypt before upload with offline/separate restore key. Never upload unencrypted user data.
- Keep object storage private, scoped credential, HTTPS, integrity checksum and bounded retention. Verify free-only quota and estimated next archive before sending. Initially keep latest two daily successful encrypted backups if <= 18 GiB combined on free-only account (<= 8 GiB standard during trial). Retain separately encrypted local copy off VM, weekly/monthly only within actual budget. Do not delete last known-good copy before successful verification. Prune older backup data within security/privacy retention (max 30 days unless documented obligation). Add alert if quota prevents backup. Pause new admissions if loss of recovery assurance. Use object requests under 50,000/month (very few daily). Optional eligible volume backup within five cap. Does not replace logical DB backup.
- Retain a separate encrypted record of deletions, suspensions and permanently retired mail names to prevent older backups from reactivating them. Keep distinct from old DB snapshot. Reapply after restore. If latest state uncertain, leave accounts/public DNS and email disabled until reviewed. Do not restore older secrets or forward destinations blindly. Rotate compromised keys and revoke restored sessions/MCP grants when appropriate.

For V24 onward, mount the private processed photo directory as `CV_MEDIA_DIR` in both Spring and the backup environment. Use each process's absolute path to the same storage. Compose mounts it at `/app/photos`. Native development defaults to `.local/cv-photos` relative to the Java working directory. Give the backup user read access only. Never serve that directory via Nginx. The account limit includes staged uploads (10 files, 10 MiB). Unattached uploads expire after 24 hours. Cleanup runs each minute. Investigate repeated `CV_PHOTO_CLEANUP_FAILED` events and reconcile orphan files offline after a crash.

The `media-v1` encrypted database bundle contains the custom dump and only the immutable JPEGs from that PostgreSQL snapshot. Use GNU tar, private encrypted scratch space and enough room for both the plain archive and encrypted copy. Missing files or mismatched checksums require a fresh backup. Restore to a fresh database and a new `$RESTORE_TMP/<target>-photos` directory on private storage. Check the survivor list against the current ledger, then point the isolated application at the verified directory. Earlier database-only bundles have no photo data. Keep any failed restore offline.

### 5.2 Restore drill

**Publication recovery.** Starting at schema V25 every replacement receives a new public ID. The encrypted recovery ledger includes the IDs of still-approved copies. Restore keeps only IDs present in both snapshots, rotates review keys and reconciles photo references before extracting media. An older ledger with no publication IDs clears all copies. The [recovery lab](PUBLISHING.md#46-report-and-recover-public-pages) checks withdrawal, replacement, suspension and erasure. Keep traffic closed until reconciling any changes since the most recent trusted ledger. If freshness is uncertain, withdraw affected pages and require fresh owner approval.

Use `infra/scripts/backup.sh` and `infra/scripts/restore.sh` with explicit target, backup manifest/checksum validation, resource limits and production safeguards. Restore into a fresh isolated database and media volume first. Keep the live database untouched.

1. Select trusted backup and retrieve encrypted file. Verify hash and decrypt with protected key in private temporary directory.
2. Bring up clean compatible PostgreSQL container, restore schema/data via `pg_restore`, restore only referenced media and correct permissions.
3. Start application release corresponding to backup version without outbound real provider actions. Run migrations only in supported direction. Reapply latest deletion/suspension ledger, expire restored OAuth tokens/sessions where needed.
4. Validate counts, representative synthetic/authorized test profile, private isolation, claim uniqueness, CV render and mail access. Reconcile exact provider inventory against intended managed names/rules. Do not create duplicates, expose stale destinations, undo a takedown or delete unknown external records.
5. Check recovery keys and storage, test healthy ingress. Replace production only after owner approval and backup of current state. Document recovery time and data-loss window. Resume feature flags gradually.

Target recovery point <= 24h of daily backup (subject to free provider reliability). Restoration time depends on VM availability and measured drill. Test a restore before public release and periodically (at least monthly during early operation). If free VM is reclaimed or unavailable, use portable Compose on another eligible free/existing operator host with owner's domain/DNS migration procedure.

### 5.3 Observability and capacity

Use local Spring Actuator private health/readiness and lightweight metrics endpoints, Nginx safe access logs, application job and quota summaries, OCI included monitoring where free, Cloudflare dashboard and provider status. No required paid monitoring service. Health checks verify DB and app readiness with minimal workload. Public status page may show coarse operational health only. No internals. Alert owner via verified bounded account emails or dashboard alerts within quotas.

Open [the local operations dashboard](http://127.0.0.1:4200/account/moderation) after a recent administrator check. The [operations lab](OPERATIONS-LAB.md#83-operating-limits-and-alerts) documents the counters, holds and failure paths. Database size is an admission warning. Continue to monitor actual disk, backups and free allowances independently.

### Routine checks

- Provider resource/free bill status, quota consumption, compute/memory/disk, PostgreSQL connections/slow queries, backups age and failure.
- Cloudflare zone count/reserved headroom, routing rules and destinations, worker invocations/CPU and ingress errors, DNS reconciliation backlog.
- Resend auth budget and security reserve. OCI webmail sends, rejects, unknown delivery, bounce/complaint/suppression, per-account quota. Pause sending immediately if abuse or provider policy risk.
- Signup growth, conflict rate, per-feature rate-limit events, file/mail storage usage, active published profiles, failed provider jobs, moderation reports.
- Log retention and secrets, security patches/dependency alerts, certificate expiry, OAuth token key health. Never record email content, recipient bodies or CV drafts.

On the target VM or a comparable ARM64 host, run 50 simultaneous requests from different verified accounts for one available handle. Check that only one succeeds. Mix 20 concurrent editor and public page requests with mail ingestion. Verify a bounded connection pool and no out-of-memory failures. Increase only after baseline. Record hardware, request mix, response errors/p95 and memory. Target reasonable sub-second cached/static and simple API operations under light load, no fixed SLA. Limit upload/mail/SSR body sizes and concurrent jobs. Protect sign-in Argon2 CPU/memory. User count alone doesn't determine capacity. If usage exceeds free capacity, reduce admission/capacity, purge expired eligible data, optimize and inform users. No automatic purchases.

## 6. Domain and attribution migration

One public config change updates application identity, but registrar and provider bindings are external. Old published links/downloaded PDFs/email addresses cannot automatically carry over to a new domain without continued control of the old domain. Handle ownership remains independent.

### 6.1 Prepare (before changing config)

1. Obtain/control new domain and add it to Cloudflare. Backup existing DNS records. Inventory root/wildcard, managed external mappings, email aliases, public links, OAuth apps, MCP clients, certificates, notification domain and webmail approved domain. Confirm new zone record capacity and both mail provider quotas (destination rules/destinations may be shared across accounts). Reserve headroom for migration overlap. If insufficient, perform a planned outage/ordered switch without upgrading.
2. Provision apex/wildcard DNS to same origin and necessary reserved records. Configure new TLS edge and origin certificate/validation. Validate domain ownership with Resend on new derived notification domain, OCI Email Delivery new domain DKIM/SPF/approved sender, Cloudflare MX/routing and valid DMARC. Verify destination rules in new zone. Plan mail alias change explicitly. Do not forward old aliases to new owners inadvertently. Recreate only known managed external records in new zone, and users must attach new domain/TLS to external hosting. Prepare new OAuth callback registrations. GitHub limitations may require new OAuth app. Prepare MCP authorization issuer/resource metadata and client reconnection.
3. Notify users about planned URL/alias change, external hosting setup and old domain retention. Export/backup, take maintenance window for high-risk routing changes. Test new domain in isolated staged environment or controlled smoke without publishing private data. Do not change app until required external prerequisites ready.

### 6.2 Switch

Change `BASE_DOMAIN` in exactly one selected public config file. Change brand, author handle/name or repository slug there if desired (license notice remains). Update provider zone/account IDs and credential references as needed in secrets. Don't create another source for domain. Regenerate Nginx/Worker/metadata from config. Reload/redeploy through reviewed script. Migrate provider record mapping operational metadata to new zone only after verified operations. Derive all public links, alias, footer, login/MCP origins. Clear public caches where needed. Existing cookies for old domain are invalid for new origin. Users re-login. OAuth issuer changes require revoke/reconnect old grants. New domain has new personal email address. Update forwarding rules and test incoming, outgoing, sender alignment and user ownership.

### 6.3 Validate and preserve old links

For C02, check search and claim, hosted pages, canonical and PDF links, external records, old and new sign-in, notifications, incoming and outgoing mail, MCP discovery, source links and invalid-host rejection. Confirm no old domain literal beyond historical docs/license/examples and old-domain migration support. A prior downloaded PDF remains unchanged. If owner retains old domain, set safe exact-host redirects for hosted public names and explicit supported routes. Do not redirect arbitrary path or credential-bearing OAuth callbacks. Preserve old mail aliases/forwarding only with verified same owner and capacity, warn old addresses break if domain surrendered. Don't silently discard MX or release old addresses to new users. Treat domain migration as an operator-approved deployment operation.

For an appearance or attribution change, edit the selected public settings and supply any approved logo file, then reload or redeploy. Verify the logo or text fallback, appearance modes, title, source link and footer. Repository handle and slug changes update generated links while the remote repository keeps its original location. Preserve copyright, license notices and history.

## 7. Release gate

Complete the following checks before opening public registration or advertising the corresponding features.

- [ ] Repository owner confirms actual public repository slug and existing author/license credits. Source repo published by owner/authorized operator with MIT, contributor guidance, private vulnerability reports, no real secrets/data.
- [ ] All C01–C20 acceptance criteria applicable to claimed features complete, with real provider smoke where applicable, and user/owner review of clean UI. If native sending is unavailable, record it as unmet requirement and keep that flag off. Do not claim launch complete without owner's decision.
- [ ] Provider accounts Free / Always Free eligible, current quotas checked, no paid upgrade/automatic overage. Max user, DNS, email, storage and retries enforced. Owner confirms domain, DNS and SSL. Reserve system route names and mailbox aliases.
- [ ] GitHub/Google/email signup and reset live callbacks/sender tests. Terms/privacy notice, moderation/report paths, account export/deletion and publishing consent visible.
- [ ] Hosted wildcard/public isolation, external records creation/cleanup and TLS instructions. No private cookies on wildcard. Verify exact host, origin/CSRF, no exposed DB or debug routes.
- [ ] Mail destination verified, real inbound Worker → correct private inbox and forwarded mailbox, safe MIME text, bounded storage, actual outbound approved-domain/TLS to test recipient, suppression/quota enforcement, no user SMTP credentials. Record any acceptance issue.
- [ ] MCP proper remote auth, scopes, action confirmations, revoke, tested compatible client and docs. Public advertised integrations match real test observations.
- [ ] Private backed-up data, restore drill and deletion/suspension replay. Operational config portable. Secrets rotated/protected, cert expiry/log/metrics/alerts with free resources.
- [ ] Free-tier smoke in actual home region/ARM64. Resource limits and load results recorded. No automatic spend or unbounded callbacks.
- [ ] Document rollback, provider status and manual intervention only for operational exceptions/abuse. Individual valid claims are automatic. No PRs or maintainer approvals for normal registration.

Owner authorizes deployment and real provider modifications. A coding agent can implement and validate local features immediately using fake adapters. No public action until explicitly approved.

## 8. Primary technical references

Use current official docs, verify release versions/terms at implementation and release. Use these references to verify compatibility and service limits.

### Application
- [Spring Boot system requirements](https://docs.spring.io/spring-boot/system-requirements.html), [managed dependencies](https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html), [testing](https://docs.spring.io/spring-boot/reference/testing/index.html).
- [Spring Boot externalized configuration](https://docs.spring.io/spring-boot/reference/features/external-config.html)
- [Spring Security](https://docs.spring.io/spring-security/reference/index.html)
- [Spring Security OAuth Authorization Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/authorization-server/index.html)
- [Spring AI setup/compatibility](https://docs.spring.io/spring-ai/reference/get-started/project-setup.html)
- [Spring AI MCP Server](https://docs.spring.io/spring-ai/reference/mcp/server/index.html) — HTTP starter is unauthenticated until a security layer is configured.
- [MCP authorization specification](https://modelcontextprotocol.io/specification/latest/basic/authorization) — implement chosen client-supported revision.
- [Official MCP Inspector](https://github.com/modelcontextprotocol/inspector)
- [Angular version compatibility](https://angular.dev/reference/versions), [Reactive Forms](https://angular.dev/guide/forms/reactive-forms), [server and hybrid rendering](https://angular.dev/guide/ssr).
- [PostgreSQL version policy](https://www.postgresql.org/support/versioning/), [PostgreSQL constraints](https://www.postgresql.org/docs/current/ddl-constraints.html), [pg_dump](https://www.postgresql.org/docs/current/app-pgdump.html), [pg_restore](https://www.postgresql.org/docs/current/app-pgrestore.html).
- [Spring Boot Testcontainers integration](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html), [Docker Compose production use](https://docs.docker.com/compose/how-tos/production/), [Compose variable precedence](https://docs.docker.com/compose/how-tos/environment-variables/variable-interpolation/), [GitHub Actions billing/usage](https://docs.github.com/en/actions/concepts/billing-and-usage).

### Hosting and identity
- [OCI Always Free resources](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm), [OCI Free Tier FAQ](https://www.oracle.com/cloud/free/faq/).
- [Cloudflare DNS records and per-zone limits](https://developers.cloudflare.com/dns/manage-dns-records/), [wildcard DNS](https://developers.cloudflare.com/dns/manage-dns-records/reference/wildcard-dns-records/), [DNS records reference](https://developers.cloudflare.com/dns/manage-dns-records/reference/dns-record-types/), [scoped API tokens](https://developers.cloudflare.com/fundamentals/api/get-started/create-token/).
- [Cloudflare Universal SSL](https://developers.cloudflare.com/ssl/edge-certificates/universal-ssl/), [Full (strict) origin mode](https://developers.cloudflare.com/ssl/origin-configuration/ssl-modes/full-strict/), [Origin CA](https://developers.cloudflare.com/ssl/origin-configuration/origin-ca/).
- [GitHub OAuth apps](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/creating-an-oauth-app), [Google OAuth web server flow](https://developers.google.com/identity/protocols/oauth2/web-server).

### Email
- [Cloudflare Email Service and plans](https://developers.cloudflare.com/email-service/), [Email Service limits](https://developers.cloudflare.com/email-service/platform/limits/), [routing rules](https://developers.cloudflare.com/email-service/configuration/email-routing-addresses/), [Email Worker runtime API](https://developers.cloudflare.com/email-service/api/route-emails/email-handler/), [Workers limits](https://developers.cloudflare.com/workers/platform/limits/).
- [Cloudflare routing API](https://developers.cloudflare.com/api/email-routing/rules/).
- [Resend pricing](https://resend.com/pricing), [verified domains](https://resend.com/docs/dashboard/domains/introduction), [sending API](https://resend.com/docs/api-reference/emails/send-email), [acceptable use](https://resend.com/legal/acceptable-use). No cold/unconsented outgoing correspondence through this provider.
- [OCI Email Delivery FAQ](https://www.oracle.com/application-development/email-delivery/faq/), [approved sender and approved domain](https://docs.oracle.com/en-us/iaas/Content/Email/Reference/gettingstarted_topic-Create_an_approved_sender.htm), [SMTP credentials](https://docs.oracle.com/en-us/iaas/Content/Identity/access/working-with-smtp-credentials.htm), [SMTP regional connection](https://docs.oracle.com/en-us/iaas/Content/Email/Reference/gettingstarted_topic-Configure_the_SMTP_connection.htm), [OCI port 25 restriction](https://docs.oracle.com/en-us/iaas/releasenotes/changes/f7e95770-9844-43db-916c-6ccbaf2cfe24/).

### Security and accessibility
- [OWASP Multi-Tenant Security](https://cheatsheetseries.owasp.org/cheatsheets/Multi_Tenant_Security_Cheat_Sheet.html), [Password Storage](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html), [File Upload](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html), [CSRF Prevention](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html), [Session Management](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html), [WCAG 2.2](https://www.w3.org/TR/WCAG22/).

## Webmail operator checks

Local Spring uses a simulated routing inventory and a local relay. An ACCEPTED local message exists only in Sent. This setup needs PostgreSQL and the native launcher. Never set MAIL_TEST_INGRESS on a development installation with personal data. It exists only for disposable integration tests. Keep EMAIL_ROUTING_ENABLED and WEBMAIL_SEND_ENABLED false outside an approved controlled trial.

### Worker and routing

Use one dedicated Cloudflare account inventory and the configured zone. Never share forwarding destinations with unrelated rules. Stop if the inventory cannot be read fully, an unexpected rule exists, another service uses a destination, or an invitation ID was lost. Inspect provider state before retrying removal. Follow [routing setup](#34-incoming-personal-mail) where applicable. Confirm the account's [actual limits](https://developers.cloudflare.com/email-service/platform/limits/) first. Reserve 25 entries for other use and cap admissions at 150 or a lower MAIL_ROUTE_CAP. Also verify the global app-data and provider budgets. Do not activate a catch-all.

After owner approval deploy [worker.mjs](../infra/email-worker/worker.mjs) as an [Email Worker](https://developers.cloudflare.com/email-service/api/route-emails/email-handler/). Derive the Worker's BASE_DOMAIN from the same installation configuration. Set the server's CF_ACCOUNT_ID, CF_ZONE_ID, MAIL_WORKER_NAME and restricted CF_EMAIL_ROUTING_TOKEN. Use a dedicated random MAIL_WORKER_SHARED_SECRET of at least 32 bytes on Spring and as a Worker secret. For rotation put the old key in MAIL_WORKER_PREVIOUS_SECRET on Spring briefly, change the Worker to the new key, verify and remove the old key. Require HTTPS, clock sync, no redirects and no request or payload logging. Ingress is limited to resolve, inbound and forward-status under /internal/mail. Test mismatched recipients, invalid credentials, the 90-second route binding, a 2 MiB boundary, delivery reports, duplicate attempts and a controlled verified forward. Investigate rising FULL, OVERSIZE, UNCERTAIN, rejected requests or stale leases using aggregate counts. Keep real users off until monitored end-to-end delivery and cleanup pass.

### Personal relay

[Oracle's overview](https://docs.oracle.com/en-us/iaas/Content/Email/Concepts/overview.htm) warns that Email Delivery is not optimized for personal correspondence. The adapter is a candidate only. Obtain explicit permission for user-generated one-to-one correspondence, verify a zero-cost allowance and a hard spend limit, approved sender domain, SPF, DKIM, DMARC and the [regional submission endpoint](https://docs.oracle.com/en-us/iaas/Content/Email/Reference/gettingstarted_topic-Configure_the_SMTP_connection.htm). Verify encryption of VM storage and backups and disable sensitive access logs. If any check fails, leave sending off. Never substitute the account email credential.

After approval only, configure production-only OCI_SMTP_HOST, OCI_SMTP_USERNAME, OCI_SMTP_PASSWORD, WEBMAIL_DAILY_LIMIT and WEBMAIL_MONTHLY_LIMIT. Zero or absent limits disable the adapter. The maximum is 80 per rolling day and 2,400 per 31 days, including provider attempts. Set WEBMAIL_APPROVED=true and WEBMAIL_SEND_ENABLED=true only for an authorized trial. Verify STARTTLS on 587, hostname verification, acceptance, bounce, throttling and suppression using a controlled recipient. Delivery needs separate evidence. Keep routing independently operable by switching WEBMAIL_SEND_ENABLED off and restarting. Check outstanding jobs before restoring it. Never manually replay an uncertain submission without confirming the provider outcome.

For each provider-authenticated feedback event, match the server Message-ID to its receipt UUID. An operator with restricted database write access can record one verified event using bound parameters. Do not infer delivery from acceptance or untrusted inbound messages.

```sql
INSERT INTO platform.mail_feedback(receipt,outcome) VALUES ($1,$2) ON CONFLICT DO NOTHING;
```

Allowed outcomes are DELIVERED, BOUNCED and COMPLAINT. Confirm the resulting state in outbound_mail. Restrict access to this table. A rejection, bounce or complaint suppresses the recipient for 90 days. One complaint or two adverse results pause that sender during the 31-day charge window. Eight pause the service. Review complaints immediately and disable sending on abuse or missing feedback. Live feedback collection, alerts and reconciliation must be rehearsed before launch.
