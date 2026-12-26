# Build and learning guide

Use this page from the repository root in **Windows PowerShell**. Each terminal has its own current directory and environment variables. Keep passwords and actual session cookies out of screenshots, Git and chat.

| I want to… | Go to |
| --- | --- |
| Start the prepared app | [Open the preview](#1-open-the-preview) |
| Rebuild or run tests | [Tools](#2-select-local-tools), [Java and PostgreSQL](#3-database-and-backend), [Angular](#4-angular-and-browser-checks) |
| Search, claim and release a name | [Phase 2 lab](#10-phase-2-handles-lab) and [wildcard routing](#native-wildcard-check) |
| Set up external hosting in simulation | [Phase 5 DNS lab](#11-phase-5-dns-lab) and [recovery lessons](DNS.md) |
| Test a connected MCP client and revoke access | [Native MCP lab](#13-phase-7-mcp-lab) and [six lessons](MCP.md) |
| Try the private Inbox and local relay | [Webmail commands](#12-phase-6-webmail-lab) and [walkthrough](WEBMAIL.md) |
| Test account email without a provider | [Account mail checks](#account-mail-checks) |
| Create and test a private CV, including PDF export | [Phase 3 commands](#15-cv-editor) and [nine lessons](CV.md) |
| Check publishing and the complete local release | [Publishing](#16-publishing) and [local acceptance](#17-local-acceptance) |
| Keep future sessions consistent | [Response and commenting rules](#5-response-format) |
| Review changes and commits | [Git practice](#6-git-practice) |
| Learn the Java request path | [Read the code](#7-read-the-code) |
| Understand the SQL and configuration | [Migration and configuration notes](#8-migrations-and-configuration) |

## 1. Open the preview

On the prepared Windows checkout, open the repository folder in the editor and run this in its terminal.

```powershell
node .local/start.mjs
```

Open [the preview](http://127.0.0.1:4200/). Leave the terminal open while working. This convenience command checks the existing local PostgreSQL, Spring and Angular processes and starts missing services. It needs the prepared tools, existing database and compiled JAR. A running Java process keeps its old code until a restart. For code changes use sections 2–4. For a new checkout use [the prerequisites](OPERATIONS.md#21-install-prerequisites), [local environment templates](OPERATIONS.md#22-public-metadata-and-secret-configuration) and [database setup](OPERATIONS.md#24-native-development-and-tests) first. The ignored `.local` directory is specific to this machine.

## 2. Select local tools

Run this block once per fresh terminal on the prepared computer. It changes only this terminal. The checks should report Java 21 and Node 24. On a fresh computer with those versions already configured, skip the portable tool paths.

```powershell
$root = (Get-Location).Path
$env:JAVA_HOME = "$root\.local\jdk-21.0.13.1+2"
$env:PATH = "$env:JAVA_HOME\bin;$root\.local\node-v24.24.0-win-x64;$root\.local\apache-maven-3.9.15\bin;$env:PATH"
$env:MAVEN_USER_HOME = "$root\.local\maven"
$env:MAVEN_OPTS = "-Dmaven.repo.local=$root\.local\m2 -Duser.home=$root\.local"
$env:npm_config_cache = "$root\.local\npm-cache"
$env:NG_CLI_ANALYTICS = 'false'
java -version
node --version
npm.cmd --version
```

## 3. Database and backend

This machine runs real PostgreSQL 18 on loopback port 55438. The binaries are under `.local/pg` and the data is under `.local/pg-data`. Development uses `madethis`. The explicit test switch selects `madethis_test`. Both contain disposable development data. No cloud login, domain configuration or provider credential is needed. The password file is private. The local example password is unsuitable for deployment.

```powershell
.\.local\pg\bin\pg_ctl.exe status -D .local\pg-data
netstat -ano -p TCP | Select-String '127\.0\.0\.1:55438 .*LISTENING'
```

The two checks should show the same process ID. A sandbox may hide a running process from `pg_ctl`. If the port is already listening, check the status in a normal PowerShell terminal and verify the process path before starting another instance. Keep unrelated PostgreSQL services untouched. If the dedicated server is stopped, start it before the build.

```powershell
.\.local\pg\bin\pg_ctl.exe start -D .local\pg-data -l .local\pg.log -w -o "-p 55438 -h 127.0.0.1 -c max_connections=20 -c shared_buffers=32MB"
```

Run the backend checks using the tools from section 2. The wrapper compiles Java, runs tests, and packages a JAR. `-o` uses cached dependencies, `-B` selects batch output and `-ntp` suppresses transfer progress. Omit `-o` for the first download or after adding dependencies. Expect `BUILD SUCCESS`. Investigate failures in `backend/target/surefire-reports` before restarting.

```powershell
$env:USE_LOCAL_TEST_POSTGRES = 'true'
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
Set-Location ..
```

With the old backend stopped, use this from the root in terminal 1. It copies the JAR before launch so Windows can rebuild the original. Flyway applies pending migrations on startup.

```powershell
node infra/scripts/local.mjs backend
```

In another terminal, check readiness. An available database should give `UP`. The second URL needs the frontend running.

```powershell
curl.exe -fsS http://127.0.0.1:8081/actuator/health/readiness
curl.exe -fsS http://127.0.0.1:4200/api/v1/config
```

Stop foreground servers with Ctrl+C in their own terminals. To stop this dedicated database after the app and tests have closed, run `.\.local\pg\bin\pg_ctl.exe stop -D .local\pg-data -m fast -w`. Keep the data directory for the next start. Never stop another application's PostgreSQL instance.

### Account mail checks

Run these focused checks from the root with the tools and test PostgreSQL cluster above. `-Dtest` selects one test class. The first checks migration history. The second uses committed synthetic users in `madethis_test` and requires an empty test mail budget. The third intercepts HTTP requests in memory. The full `verify` command in section 3 includes all three and builds the JAR for the preview.

```powershell
$env:USE_LOCAL_TEST_POSTGRES = 'true'
Set-Location backend
.\mvnw.cmd -o -B -ntp -Dtest=FoundationTest test
.\mvnw.cmd -o -B -ntp -Dtest=AccountMailTest test
.\mvnw.cmd -o -B -ntp -Dtest=AccountMailSenderTest test
Set-Location ..
```

In the separate running backend, check the private tool route with these commands. `-o NUL` discards the body so no link is printed. `-w` reports the status. Expect `UP`, then `200`, `403` and `403`. A new process starts with an empty inbox. Maven tests use their own Java process and never populate the running preview.

```powershell
curl.exe -fsS http://127.0.0.1:8081/actuator/health/readiness
curl.exe -sS -o NUL -w "private preview %{http_code} %{size_download} bytes\n" -H "X-Local-Inbox: preview" http://127.0.0.1:8081/dev/mail
curl.exe -sS -o NUL -w "missing header %{http_code}\n" http://127.0.0.1:8081/dev/mail
curl.exe -sS -o NUL -w "browser origin %{http_code}\n" -H "Origin: http://127.0.0.1:4200" -H "X-Local-Inbox: preview" http://127.0.0.1:8081/dev/mail
```

After you submit the [signup form](http://127.0.0.1:4200/account/signup), this optional command displays **sensitive test links**. Use only on a private terminal with synthetic accounts. No browser, cloud email account, Docker engine or key is needed. A restart discards all previews. See [inbox restrictions and troubleshooting](OPERATIONS.md#28-account-mail-checks).

```powershell
Invoke-RestMethod -Uri 'http://127.0.0.1:8081/dev/mail' -Headers @{ 'X-Local-Inbox' = 'preview' }
```

## 4. Angular and browser checks

In terminal 2, repeat section 2. Use `npm.cmd ci` inside `frontend` once on a clean checkout or after a lockfile change. It recreates dependencies, so stop the Angular server first. The local workspace already has them installed.

```powershell
node --test infra/scripts/local.test.mjs
Set-Location frontend
npm.cmd run format:check
npm.cmd run lint
npm.cmd run test:ci
npm.cmd run build
$env:EDGE_BROWSER = 'true'
npm.cmd run e2e
npm.cmd start
```

Formatting checks source layout. Lint checks code and templates. Vitest runs the component tests. The production build compiles the app. Playwright opens headless Edge and starts or reuses Angular against the running backend. Run `npm.cmd start` only if port 4200 is free. Use `Set-Location ..` to return to the root. For the optional Docker and Nginx checks see [Compose](OPERATIONS.md#23-local-compose).

### Focused session checks

With the backend running, repeat just the Playwright session example in `frontend`. This makes a fresh anonymous session, intentionally fails one write and signs that session out. To test the gateway variant, use `$env:TEST_GATEWAY = 'true'` only with the local stack already listening on 8080. Remove that variable to return to 4200.

```powershell
$env:EDGE_BROWSER = 'true'
npm.cmd run e2e -- session.spec.ts
```

From the repository root in a different terminal, inspect only HTTP statuses. The first request creates a temporary session. The second deliberately lacks a cookie and CSRF token. Neither command prints a secret. Expect 200 then 403.

```powershell
curl.exe -sS -o NUL -w "%{http_code}\n" http://127.0.0.1:4200/api/v1/auth/csrf
curl.exe -sS -o NUL -w "%{http_code}\n" -X POST -H "Origin: http://127.0.0.1:4200" http://127.0.0.1:4200/api/v1/auth/logout
```

## 5. Response format

In each project answer lead with the result or direct answer. Include a link to this guide. For implementation work, briefly teach a concrete example, link the relevant source, report checks actually run and unverified behavior, note local Git state and any required manual setup, give three to five short review questions and identify the next checkpoint. Keep copyable commands here. For a conceptual question, focus on the explanation and preserve the current checkpoint. Keep routine progress updates brief.

**Standing code instructions** — Assume a reader who knows little Java syntax. Begin every handwritten code file with a short multiline explanation, usually seven or eight lines, covering purpose, inputs, outputs and collaborating files. Introduce each logical block. Explain each meaningful line beside it or directly above when syntax requires. Include operators, parameters, return types, annotations, implicit Spring behavior, failure paths and why the check exists. Group matching braces, multiline strings and attributes where an intervening comment would change the program. Put the lessons in the source, including tests. Keep them synchronized as behavior changes. Follow [the repository instructions](../AGENTS.md) and update this guide as part of each change.

## 6. Git practice

These commands inspect the branch, recent history, working files and whitespace. They are safe to repeat. See [the original Git walkthrough](OPERATIONS.md#25-local-git-walkthrough) for setup, staging, branches and undoing an accidental stage.

```powershell
git status --short --branch
git log -5 --oneline
git diff --stat
git diff --check
git diff --cached --stat
git diff --cached --check
```

The next block records the completed 1.1 workflow. Do not repeat branch creation or past commits. `switch -c` starts a local branch, `add --` stages the named paths, `--cached` checks the staged snapshot and `commit` saves local history. No remote is changed.

```powershell
git switch -c feature/identity
git add -- backend/src README.md docs/OPERATIONS.md docs/PROJECT.md docs/README.md docs/ROADMAP.md
git diff --cached --stat
git diff --cached --check
git commit -m "feat: enforce verified identity ownership and single-use account tokens"
git status --short --branch
git log -1 --oneline
```

### Checkpoint 1.2

The session work stays on `feature/identity`. Review the entire diff and any new paths before staging. The first snapshot groups the browser changes and tests. The second groups the teaching changes, reference material and progress. The following is the command record for this checkpoint. Do not replay the commits.

```powershell
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src/main/java/org/madethis/platform/config/BrowserSessionController.java backend/src/main/java/org/madethis/platform/config/BrowserSessionFilter.java backend/src/main/java/org/madethis/platform/config/HttpSecurityConfiguration.java backend/src/test/java/org/madethis/platform/config/BrowserSessionTest.java backend/src/test/java/org/madethis/platform/FoundationTest.java frontend/e2e/session.spec.ts infra/nginx.conf.template docs/openapi.json
git diff --cached --stat
git diff --cached --check
git commit -m "feat: protect browser sessions and require same-origin logout proof"
git add -- .env.example .env.secrets.example .github/workflows/ci.yml AGENTS.md README.md backend/pom.xml backend/src config/project.env docs frontend infra
git diff --cached --stat
git diff --cached --check
git commit -m "docs: teach the source line by line and centralize the Windows build guide"
git status --short --branch
git log -2 --oneline
```

### Checkpoint 1.3

These commands record the local work on `feature/identity`. Do not replay the commit. Review new files alongside `git diff` because untracked files are absent from that output. The staged check covers them too. Stop before committing if any unexpected file appears. The commit changes local history only.

```powershell
git status --short --branch
git diff --stat
git diff
git diff --check
git add -- backend/src README.md docs/BUILD.md docs/OPERATIONS.md docs/PROJECT.md docs/README.md docs/ROADMAP.md
git diff --cached --stat
git diff --cached --check
git commit -m "feat: reserve account mail capacity and capture local notifications"
git status --short --branch
git log -1 --oneline
```

## 7. Read the code

Start with [PlatformApplication.java](../backend/src/main/java/org/madethis/platform/PlatformApplication.java). Java calls `main`. Spring starts the embedded Tomcat web server, creates shared objects and applies migrations. In [Installation.java](../backend/src/main/java/org/madethis/platform/config/Installation.java), read the method signature `PublicIdentity identity(Environment settings, Logo logo)` from left to right. `PublicIdentity` is the return type, `identity` is the method name and the parentheses contain two parameters. `@Bean` asks Spring to keep the result for reuse. `settings.getRequiredProperty("BASE_DOMAIN")` calls a method on the settings object. A missing setting stops startup.

Trace the two browser requests and the internal account mail call.

1. **Search** — [App](../frontend/src/app/app.ts) requests `GET /api/v1/config`. The [browser filter](../backend/src/main/java/org/madethis/platform/config/BrowserSessionFilter.java) checks the host. [ConfigController](../backend/src/main/java/org/madethis/platform/config/ConfigController.java) returns the prepared public identity. A submitted search then calls [ClaimController](../backend/src/main/java/org/madethis/platform/claim/ClaimController.java) for a database-backed availability check. Spring separately checks database connectivity for readiness.
2. **Session** — The [browser test](../frontend/e2e/session.spec.ts) asks the [session controller](../backend/src/main/java/org/madethis/platform/config/BrowserSessionController.java) for a request token. Tomcat sends a cookie that page scripts cannot read. To sign out, the browser sends that cookie automatically and the script supplies `X-CSRF-TOKEN`. The filter checks the exact origin, the session age and the request budget. [Spring Security](../backend/src/main/java/org/madethis/platform/config/HttpSecurityConfiguration.java) checks the token, invalidates the session, clears its cookie and directs the browser to `/`. The [negative tests](../backend/src/test/java/org/madethis/platform/config/BrowserSessionTest.java) change one input at a time.

3. **Account email** — Follow [the test](../backend/src/test/java/org/madethis/platform/auth/AccountMailTest.java) into [AccountMailService.request](../backend/src/main/java/org/madethis/platform/auth/AccountMailService.java). In `transactions.execute(transaction -> { ... })`, the braces contain work Spring runs on one database connection. If the work throws an exception, Spring undoes the reservation and token together. On success it commits, then `sender.send(message)` runs. This keeps the database lock out of the network wait.

For example, two people request verification when 62 verification attempts have already used today's allowance. The [repository](../backend/src/main/java/org/madethis/platform/auth/AccountMailRepository.java) makes the second writer wait. After the first commits attempt 63, the second counts 63 and inserts nothing. Recovery can still use the remaining 27 attempts if no other limit has been reached. A separate test intentionally sets a short lock timeout. PostgreSQL code `55P03` proves the second connection had to wait.

| Java notation | Read it this way |
| --- | --- |
| `Type name = expression;` | Evaluate the right side and store it under a typed name. A semicolon finishes the statement. |
| `var`, `new`, `this` | Infer a local type at compile time, construct an object, refer to the current instance. |
| `static`, `final`, `private` | Belongs to the class, cannot be reassigned, accessible only within the declaring class and its nested types. A final reference can still point to a mutable object. |
| `!`, `&&`, `\|\|` | Negation, both conditions, either condition. The last two can skip evaluation of the right-hand side. |
| `==` and `.equals(...)` | For objects, compare references with `==`. Strings use `.equals(...)` to compare text. |
| `condition ? a : b` | Choose a value based on a true or false test. |
| `request -> ...` and `Type::method` | Pass a small function or refer to a method for later execution. |
| `Optional<UUID>` and `byte[]` | An account identifier that can be absent, and an array of bytes. |

## 8. Migrations and configuration

Flyway stores a checksum for each applied migration. Keep [V1](../backend/src/main/resources/db/migration/V1__platform_schema.sql), [V2](../backend/src/main/resources/db/migration/V2__account_identity.sql), [V3](../backend/src/main/resources/db/migration/V3__account_mail_budget.sql), [V4](../backend/src/main/resources/db/migration/V4__account_access.sql) [V5](../backend/src/main/resources/db/migration/V5__account_settings.sql), [V6](../backend/src/main/resources/db/migration/V6__handle_registry.sql), [V7](../backend/src/main/resources/db/migration/V7__claim_limits.sql) and [V8](../backend/src/main/resources/db/migration/V8__claim_cooldown.sql) byte-for-byte unchanged. Add a new migration for a schema change. V1 creates the `platform` namespace. V3 records notification attempts without addresses or message content. Read V2 with the notes below.

| V2 lines | What the SQL does |
| --- | --- |
| 3–6 | Create `users`. Give each user a unique UUID. Store display casing and generate a lowercase comparison key. |
| 7–12 | Track verification and an optional encoded password. New accounts are pending. Timestamp defaults use database time. A version number starts at zero. |
| 14–22 | `CHECK` rejects invalid combinations. A verified timestamp and status must agree. A prefix check alone cannot encode a password. |
| 24–27 | The unique index includes only verified addresses. If two users verify the same address at once, PostgreSQL prevents duplicate ownership. |
| 29–37 | Each provider and subject pair identifies one login. `REFERENCES` requires an existing owner. `ON DELETE CASCADE` removes the linked identity when its owner is finally removed. |
| 39–47 | Store elevated grants separately. The combined primary key prevents duplicate grants. Revoking public access leaves deployment-specific permissions to the operator. |
| 49–57 | Store a 32-byte digest, owner, purpose, issue time, expiry and optional consumption time. A null consumption time means unused. |
| 58–68 | `CASE` selects the maximum lifetime. Consumption must happen during that window. The repository also checks the unused state in the same update. |
| 70–73 | The owner and purpose index supports revocation. The expiry index supports ordered cleanup. |

Strict JSON rejects inline comments. Use these notes beside those files. Generated lockfiles, downloaded tools and the standard Maven Wrapper remain unedited.

| File | How to read it |
| --- | --- |
| [package.json](../frontend/package.json) | `scripts` maps npm commands to tools. `dependencies` are used by the app. `devDependencies` cover compilation and testing. The lockfile fixes the actual installed tree. |
| [angular.json](../frontend/angular.json) | Follow `projects → madethis → architect`. The build starts at `src/main.ts`, copies public assets and loads `src/styles.scss`. Production sets size budgets. Development enables source maps. Serve and test select their respective builders. |
| [proxy.conf.json](../frontend/proxy.conf.json) | `/api/**` selects backend paths. `target` points to the loopback JVM. `changeOrigin: false` preserves the original browser host for validation. |
| [OpenAPI](openapi.json) | `paths` lists each method and status. `components` defines cookie schemes, shared errors and the public response schema. A `$ref` reuses a definition. |

### Checking the GitHub run

Open **Actions → Foundation → verify** for the pushed commit. Start with the first failed step. A failed job can still have passing application tests. The [first run](https://github.com/IttehadT/madethis/actions/runs/51788479975/job/160104058598) passed Spring and Angular, then stopped while building the backend container. The [Maven Wrapper](../backend/mvnw) selects a tarball when `unzip` is missing. Its bytes differ from the ZIP pinned in [the wrapper settings](../backend/.mvn/wrapper/maven-wrapper.properties).

The [fix in the build stage](../infra/backend.Dockerfile) installed `unzip`. The [run for 4ab8f58](https://github.com/IttehadT/madethis/actions/runs/51791513475/job/160113731770) passed on GitHub's temporary Ubuntu 24.04 machine. The [workflow](../.github/workflows/ci.yml) used the example settings, started real PostgreSQL with Testcontainers, built Angular and started Compose. Playwright exercised the site through Nginx. The final checks confirmed HTTP 421 for an unknown host and 404 for public access to the private health route. Cleanup succeeded. This run covered the code through Phase 1. There was no production deployment.

**Review the failure**

1. Why could Spring pass before the container failed? The runner and the Docker builder have separate tools. Both run the wrapper.
2. Why did two downloads of the same Maven version differ? ZIP and tar.gz store different bytes. The checksum identifies the exact archive.
3. Which step proves the browser reached the assembled stack? Look for **Exercise the complete local deployment through Nginx**. Cleanup runs even after a failure.

On a Docker-enabled machine, run this reproduction from the repository root. It needs network access for packages and build dependencies. The temporary build stage checks the Maven download and packages the JAR without starting any service.

```powershell
docker build --no-cache --progress=plain --target build -f infra/backend.Dockerfile .
```

Expect the wrapper to pass checksum validation and Maven to report `BUILD SUCCESS`. Never disable verification or replace a checksum based on an unexpected download. For the full test, follow [the Compose guide](OPERATIONS.md#23-local-compose) or check the new GitHub run through the Nginx browser checks and cleanup. Match the run's commit with `git log -1 --oneline origin/main` after fetching the latest branch.

**CI repair command record.** The separate worktree starts from the failed `main` revision. This keeps unrelated feature commits out of the authorized push. Review the changed files before staging. Stop if the fast-forward fails or the server has moved. These historical commands are for reference.

```powershell
git worktree add -b fix/maven-wrapper-zip .local/ci-maven-zip main
git -C .local/ci-maven-zip diff --check
git -C .local/ci-maven-zip diff
git -C .local/ci-maven-zip add -- infra/backend.Dockerfile docs/BUILD.md docs/OPERATIONS.md
git -C .local/ci-maven-zip diff --cached --stat
git -C .local/ci-maven-zip diff --cached --check
git -C .local/ci-maven-zip commit -m "fix: install unzip for the checksum-pinned Maven wrapper in Docker"
git -C .local/ci-maven-zip switch main
git -C .local/ci-maven-zip merge --ff-only fix/maven-wrapper-zip
git -C .local/ci-maven-zip push origin main
git -C .local/ci-maven-zip ls-remote origin refs/heads/main
```

**Local follow-up.** From the repository root on `feature/handles`, we checked that the temporary checkout contained only the published revision and no local files, then removed that checkout. The merge took the verified fix into the feature branch. `--no-commit` stopped for review of the staged changes. The final comparison checks that the local Dockerfile matches the one GitHub built. These commands made no remote changes.

```powershell
git worktree list
git -C .local/ci-maven-zip status --short --branch --ignored
git worktree remove .local/ci-maven-zip
git merge --no-ff --no-commit main
git diff --cached --check
git diff --cached
git commit -m "Merge verified CI build fix from main into feature/handles"
git diff --exit-code main -- infra/backend.Dockerfile
```

The verification record stays on the feature branch. Stage only the reviewed guides and check that the working tree is clean after committing.

```powershell
git diff --check
git diff -- README.md docs/BUILD.md docs/OPERATIONS.md docs/README.md docs/ROADMAP.md
git add -- README.md docs/BUILD.md docs/OPERATIONS.md docs/README.md docs/ROADMAP.md
git diff --cached --stat
git diff --cached --check
git commit -m "docs: record passing GitHub checks and remaining container exercise"
git status --short --branch
```

## 9. Phase 1 identity lab

[Lessons, examples and review answers](IDENTITY.md) follow each checkpoint. For the first compile after a dependency change run `.\mvnw.cmd -B -ntp compile` in `backend` to populate the cache. Then follow sections 3 and 4. Restart the backend after packaging. Tests create disposable accounts and use the development mail budget. Use only a native test preview with synthetic data. A local process restart clears captured links, sessions and short cooldowns. PostgreSQL retains the account rows and overall budget.

```powershell
# From the repository root with the tools from section 2
$env:USE_LOCAL_TEST_POSTGRES = 'true'
Set-Location backend
.\mvnw.cmd -B -ntp compile
.\mvnw.cmd -o -B -ntp verify
Set-Location ..\frontend
$env:EDGE_BROWSER = 'true'
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/app.ts src/app/app.html src/app/app.scss src/app/app.config.ts src/main.ts e2e/identity.spec.ts
npm.cmd run lint
npm.cmd run build
npm.cmd run e2e
Set-Location ..
```

Prettier writes the listed paths. The HTTP smoke tests require the updated backend running. If Node reports `spawn EPERM`, use a local Windows terminal permitted to start child processes.

The final frontend pass also ran `npm.cmd run format:check` before lint and `npm.cmd run test:ci` before build. Navigate to [Sign in](http://127.0.0.1:4200/account/login) and use [the exercises](IDENTITY.md#walkthrough-for-review) for the additional two-profile check. When testing from a single computer, repeated browser runs may share a 60-request minute and a 12-attempt account limit. Wait for a fresh minute if you see 429. Repeated signup requests also share the ten-message hourly limit. Do not raise limits just to repeat a test.

**Gateway check.** In a separate frontend terminal after starting a loopback-only gateway on port 8080, run the following. The development mail preview must remain hidden. Three Playwright cases use direct native inbox access or native provider fixtures and are deliberately excluded here. A local Windows Nginx check used the built browser directory and loopback upstream in place of the container paths. [GitHub Actions](#checking-the-github-run) also exercised the Phase 1 gateway in Compose.

```powershell
$env:EDGE_BROWSER = 'true'
$env:TEST_GATEWAY = 'true'
npm.cmd run e2e
Remove-Item Env:TEST_GATEWAY
curl.exe -sS -o NUL -w 'unknown host %{http_code}\n' -H 'Host: unknown.test' http://127.0.0.1:8080/
curl.exe -sS -o NUL -w 'health %{http_code}\n' http://127.0.0.1:8080/actuator/health
curl.exe -sS -o NUL -w 'mail %{http_code}\n' -H 'X-Local-Inbox: preview' http://127.0.0.1:8080/dev/mail
curl.exe -sS -o NUL -w 'deep link %{http_code}\n' http://127.0.0.1:8080/account/login
curl.exe -sS -o NUL -w 'provider list %{http_code}\n' http://127.0.0.1:8080/api/v1/auth/providers
curl.exe -sS -o NUL -w 'unauthenticated settings %{http_code}\n' http://127.0.0.1:8080/api/v1/auth/me
```

Expected results in order are 421, 404, 404, 200, 200 and 403. The local Edge test initially hit the request limit. The client now reuses one masked CSRF proof on a page until authentication changes or a request is denied. The [Angular regression test](../frontend/src/app/features/account/account-api.spec.ts) counts requests and verifies that rejected writes are never replayed.

### Checkpoint 1.4

Local history on `feature/identity`. Review new files and the staged summary before saving this checkpoint. No push.

```powershell
git status --short --branch
git diff --stat
git diff --check
git add -- README.md docs backend/pom.xml backend/src frontend/src frontend/e2e infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: verify email before choosing a password"
git status --short --branch
```

### Checkpoint 1.5

Local history on `feature/identity`. Review new files and the staged summary before saving this checkpoint. No push.

```powershell
git status --short --branch
git diff --stat
git diff --check
git add -- README.md docs backend/pom.xml backend/src frontend/src frontend/e2e infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: rotate authenticated sessions and revoke access on password reset"
git status --short --branch
```

### Checkpoint 1.6

Local history on `feature/identity`. Review new files and the staged summary before saving this checkpoint. No push.

```powershell
git status --short --branch
git diff --stat
git diff --check
git add -- README.md docs backend/pom.xml backend/src frontend/src frontend/e2e infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: simulate GitHub code login and protect identity ownership"
git status --short --branch
```

### Checkpoint 1.7

Local history on `feature/identity`. Review new files and the staged summary before saving this checkpoint. No push.

```powershell
git status --short --branch
git diff --stat
git diff --check
git add -- README.md docs backend/pom.xml backend/src frontend/src frontend/e2e infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: validate signed local OpenID Connect logins"
git status --short --branch
```

### Checkpoint 1.8

Local history on `feature/identity`. Review new files and the staged summary before saving this checkpoint. No push.

```powershell
git status --short --branch
git diff --stat
git diff --check
git add -- README.md docs backend/pom.xml backend/src frontend/src frontend/e2e infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: protect verified email changes, linked methods and session controls"
git status --short --branch
```

### First GitHub publication

The owner authorized the public [madethis repository](https://github.com/IttehadT/madethis). Git Credential Manager supplies the saved GitHub sign-in. Run Git commands from the repository root. This is the first-publication command record. Use the existing remote on subsequent pushes.

```powershell
git status --short --branch
git diff --check
git add -- README.md config/project.env docs/BUILD.md docs/README.md
git diff --cached --check
git commit -m "docs: record GitHub repository publication"
git switch main
git merge --ff-only feature/identity
git remote add origin https://github.com/IttehadT/madethis.git
git push --set-upstream origin main
git ls-remote --symref origin HEAD refs/heads/main
git switch feature/identity
```

The fast-forward moves local `main` to the completed Phase 1 history while preserving each commit. `origin` names the GitHub destination. `--set-upstream` makes `origin/main` the tracking branch for local `main`. The remote check should show `HEAD` pointing to `refs/heads/main` and the same commit for both refs. If a push fails, read the error before retrying. Reauthenticate with Git Credential Manager if GitHub rejects the saved sign-in.

## 10. Phase 2 handles lab

Read [the lessons](HANDLES.md) alongside the code. Use section 2 from the root. Run the rule test below without PostgreSQL. For integration tests start the dedicated test database and follow section 3. The Git blocks record local history. Do not replay these commits. Inspect new files and the working diff before staging, then review the staged summary and whitespace check. Stop if unrelated changes appear. No push.

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp -Dtest=HandlePolicyTest test
Set-Location ..
```

### Checkpoint 2.1

```powershell
git switch -c feature/handles main
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs
git diff --cached --stat
git diff --cached --check
git commit -m "feat: normalize handles and protect system names"
git status --short --branch
```

### Checkpoint 2.2

```powershell
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- README.md backend/src docs frontend/src frontend/e2e infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: check handle availability from the public search form"
git status --short --branch
```

In section 4, run `npm.cmd run e2e -- preview.spec.ts` for just the two home tests. Format edited files from `frontend` with `.\node_modules\.bin\prettier.cmd --write src/app/features/home src/app/app.spec.ts e2e/preview.spec.ts`. After restarting Spring, try `curl.exe -fsS 'http://127.0.0.1:4200/api/v1/handles/availability?handle=Samira-01'`. The status depends on local claims.

### Checkpoint 2.3

```powershell
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: assign one hosted handle per verified account atomically"
git status --short --branch
```

Run `.\mvnw.cmd -o -B -ntp -Dtest=ClaimTest test` inside `backend` with section 3's test switch to repeat both races. The test creates its own synthetic grants, waits for contenders and removes its fixtures.

### Checkpoint 2.4

```powershell
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src frontend/e2e frontend/playwright.config.ts infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: show private website ownership and claim from the account dashboard"
git status --short --branch
```

**Two-browser exercise.** On the native preview in a fresh minute, use a separate terminal with section 2 selected. This creates two disposable local accounts, consumes two local verification attempts, assigns a random test name and releases it. The development database keeps the test accounts. The exercise uses the protected native inbox so the gateway suite omits it. Keep the regular identity suite in another minute to respect the shared sign-in budget.

```powershell
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/features/home e2e playwright.config.ts
.\node_modules\.bin\prettier.cmd --write src/app/app.html src/app/app.ts
$env:EDGE_BROWSER = 'true'
$env:HANDLE_LAB = 'true'
npm.cmd run e2e
Remove-Item Env:HANDLE_LAB
Set-Location ..
```

Prettier updates formatting only. The Playwright setting selects [handles.lab.ts](../frontend/e2e/handles.lab.ts). Remove it before running section 4 again. If the exercise fails, check readiness, the browser test output and available local verification budget before retrying. Never paste an inbox link in an issue.

### Checkpoint 2.5

```powershell
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/e2e/handles.lab.ts infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: isolate unpublished hosted pages from the main application"
git status --short --branch
```

### Native wildcard check

From Phase 4 onward run `npm.cmd --prefix frontend run build` first. In a separate root terminal with section 2 tools start `node infra/scripts/local.mjs renderer` on loopback port 4000. Stop with Ctrl+C when finished. See [publishing](#16-publishing).

On this prepared Windows checkout, start section 2 from the repository root. Run the section 3 backend and section 4 Angular preview and production build first. Use a free port 8080. This renders the tracked template into the ignored native Nginx folder, changes only the listening address, upstream and compiled asset path for this machine, validates the result and starts a hidden loopback gateway. No external DNS changes are involved.

```powershell
$gateway = Join-Path $root '.local/nginx-test/nginx-1.30.2'
$domain = (Invoke-RestMethod 'http://127.0.0.1:4200/api/v1/config').baseDomain
if ($domain -notmatch '^[a-z0-9.-]+\.test$') { throw 'Expected the local test domain' }
$browser = (Resolve-Path 'frontend/dist/madethis/browser').Path.Replace('\','/')
$template = [IO.File]::ReadAllText("$root/infra/nginx.conf.template")
$conf = $template.Replace('${BASE_DOMAIN}',$domain).Replace('listen 8080','listen 127.0.0.1:8080').Replace('backend:8081','127.0.0.1:8081').Replace('renderer:4000','127.0.0.1:4000').Replace('/usr/share/nginx/html',('"' + $browser + '"'))
$wrapper = "pid logs/handles.pid; events {} http { include mime.types;`n$conf`n}"
[IO.File]::WriteAllText("$gateway/conf/handles.conf",$wrapper,[Text.UTF8Encoding]::new($false))
Push-Location $gateway
try {
  .\nginx.exe -t -c conf/handles.conf
  if ($LASTEXITCODE) { throw 'Check the generated config' }
  Start-Process -FilePath "$gateway/nginx.exe" -WorkingDirectory $gateway -ArgumentList '-c','conf/handles.conf' -WindowStyle Hidden
} finally { Pop-Location }
```

To include the gateway in the two-browser exercise, run the following after a fresh sign-in window. The browser signs in through 4200. Playwright sends the derived public Host header to 8080. Expect a neutral document, denied dashboard, denied proxy override and no session cookie. A plain HTTPS link on a local test domain needs separate DNS and TLS. Production routing remains unverified.

```powershell
Set-Location frontend
$env:EDGE_BROWSER = 'true'
$env:TEST_HOSTED = 'true'
$env:HANDLE_LAB = 'true'
npm.cmd run e2e
Remove-Item Env:HANDLE_LAB, Env:TEST_HOSTED
Set-Location ..
```

Stop only this gateway after testing. If configuration validation fails, check the generated path and the server's error log before restarting.

```powershell
Push-Location $gateway
try { .\nginx.exe -s quit -c conf/handles.conf } finally { Pop-Location }
```

### Checkpoint 2.6

```powershell
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- README.md backend/src docs frontend/src frontend/e2e infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: require reauthentication and protect released names for thirty days"
git status --short --branch
```

The release exercise now confirms the password, checks a mistyped confirmation, cancels, then deliberately releases the newly created test name. Expect the public host to return 404 immediately. The name remains held for 30 days. Use only disposable accounts. The automated SQL time changes run only in the isolated test suite.

The final check used sections 2–4, then the two-browser exercise above. These additional formatting commands ran in `frontend` before lint and the production build.

```powershell
.\node_modules\.bin\prettier.cmd --write src/app/features/account e2e/handles.lab.ts
.\node_modules\.bin\prettier.cmd --write src/app/app.scss src/app/features/home e2e/preview.spec.ts
```

A running JVM retains the previous code. Prefer Ctrl+C in the original terminal followed by section 3's backend command. The automated native restart used the following guarded alternative from the prepared root after section 2. It stops only the known local preview and drops development sessions, then launches the verified JAR. Stop if the process does not match.

```powershell
$listener = Get-NetTCPConnection -LocalAddress '127.0.0.1' -LocalPort 8081 -State Listen -ErrorAction SilentlyContinue
if ($listener) {
  $app = Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)"
  if ($app.ExecutablePath -ne "$env:JAVA_HOME\bin\java.exe" -or !$app.CommandLine.Contains("$root\.local\platform.jar")) { throw "Different service on 8081" }
  Stop-Process -Id $app.ProcessId -ErrorAction Stop
  Wait-Process -Id $app.ProcessId -Timeout 10 -ErrorAction SilentlyContinue
}
node infra/scripts/local.mjs backend
```

When the native gateway is already running, regenerate its file with the same block above, replacing only the `Start-Process` line with `.\nginx.exe -s reload -c conf/handles.conf`. This keeps the named gateway on loopback. Verify readiness and rejection of an unauthenticated release without printing sensitive headers.

```powershell
curl.exe -fsS http://127.0.0.1:8081/actuator/health/readiness
curl.exe -sS -o NUL -w 'release without proof %{http_code}' -X POST http://127.0.0.1:8080/api/v1/me/handle/release
```

Expect `UP` and 403. The gateway checks here do not verify deployed DNS or TLS.

## 11. Phase 5 DNS lab

Read [the DNS lessons](DNS.md). Start in the root with sections 2 and 3. Focused runs use the offline Maven cache and the local test database. Expect zero errors. Check the reports in backend/target/surefire-reports before continuing if a test fails. The Git commands record local history. Review the working diff and new files, stage only the listed paths, inspect the staged diff and stop on unrelated work. No remote changes.

### Checkpoint 5.1

```powershell
git switch -c feature/external-dns
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=DnsPolicyTest" test
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs
git diff --cached --stat
git diff --cached --check
git commit -m "feat: validate scoped external DNS destinations"
git status --short --branch
```

### Checkpoint 5.2

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=DnsPolicyTest,DnsFlowTest,FoundationTest" test
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: confirm session-bound DNS previews and reserve records atomically"
git status --short --branch
```

### Checkpoint 5.3

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=DnsPolicyTest,DnsFlowTest" test
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs
git diff --cached --stat
git diff --cached --check
git commit -m "feat: lease PostgreSQL DNS jobs and reject stale worker outcomes"
git status --short --branch
```

### Checkpoint 5.4

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=DnsPolicyTest,DnsFlowTest,CloudflareDnsProviderTest,FoundationTest" test
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs
git diff --cached --stat
git diff --cached --check
git commit -m "feat: reconcile managed DNS records with local and Cloudflare providers"
git status --short --branch
```

### Checkpoint 5.5

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src frontend/e2e README.md
git diff --cached --stat
git diff --cached --check
git commit -m "feat: review and track external hosting changes on the owner dashboard"
git status --short --branch
```

Repeat [the frontend checks](#4-angular-and-browser-checks) with the new backend running. For the extended native lab use a fresh rate window and two disposable test addresses. The lab exercises only local simulation. The final release action applies to its own generated name. Expect one passing browser test. If a status stalls, check the scheduler, database and current API response before retrying.

```powershell
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account e2e/handles.lab.ts
$env:EDGE_BROWSER = 'true'
$env:HANDLE_LAB = 'true'
$env:DNS_LAB = 'true'
npm.cmd run e2e
Remove-Item Env:HANDLE_LAB, Env:DNS_LAB
Set-Location ..
```

### Checkpoint 5.6

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs infra/nginx.conf.template frontend/src frontend/e2e README.md
git diff --cached --stat
git diff --cached --check
git commit -m "feat: verify DNS cleanup before hosting, release or suspension completes"
git status --short --branch
```

Run section 3 after building to restart the backend, then use the [native gateway instructions](#native-wildcard-check). With Nginx running, these commands from the root run the whole DNS lab through the gateway, followed by the ordinary gateway suite. Only the local development inbox helper uses port 8081 directly. Return to the same section to stop the temporary gateway. Do not run the lab against production.

```powershell
Set-Location frontend
$env:EDGE_BROWSER = 'true'
$env:TEST_GATEWAY = 'true'
$env:TEST_HOSTED = 'true'
$env:HANDLE_LAB = 'true'
$env:DNS_LAB = 'true'
npm.cmd run e2e
Remove-Item Env:HANDLE_LAB, Env:DNS_LAB, Env:TEST_HOSTED
npm.cmd run e2e
Remove-Item Env:TEST_GATEWAY
Set-Location ..
```

**Expected results.** The lab races two claims, blocks an invalid hostname, verifies a CNAME, returns to hosted and reconnects with A, AAAA and a scoped TXT record. It saves the synthetic mobile review under `.local/dns-mobile.png`. Confirmed release waits for cleanup before the hold. The regular gateway suite skips three native-only identity cases. The original full lab hit HTTP 429 on a sign-in burst. The gateway version now paces authentication requests across both browsers, keeping claim submissions concurrent. Allow a fresh minute between suites if the shared request budget is exhausted.

**Recovery exercise.** From `backend` after section 2 with the section 3 database switch enabled, run `.\mvnw.cmd -o -B -ntp "-Dtest=DnsFlowTest,ClaimTest,FoundationTest" test`. The isolated tests simulate an interrupted worker by expiring a lease and using a new worker over existing PostgreSQL state. They also verify a failed cleanup and a retry. The production canary, live DNS propagation and real HTTPS still require [owner checks](OPERATIONS.md#external-dns-operator-checks).

## 12. Phase 6 webmail lab

Open the [local dashboard](http://127.0.0.1:4200/account/settings) after signing in with a verified test account. Claim a name, confirm your identity and open Webmail. Use a unique address at `example.org`, simulate verification and confirm activation. Request a sample, select Reply, choose the team address, type a short message, review, confirm consent and send. Refresh Sent after the local relay tick. Only use a disposable name when practicing release. A previously activated mail name can never be reclaimed. The account waits 30 days before another claim.

Read [the lessons](WEBMAIL.md). From the root, use sections 2 and 3 and the disposable PostgreSQL instance. Check each result for zero failures and review the working diff and untracked files before staging. The Git commands record local history. Stop for unrelated changes and never replay existing commits. These steps do not push or enable providers.

### Checkpoint 6.1

```powershell
git switch -c feature/webmail
Set-Location backend
.\mvnw.cmd -B -ntp compile
.\mvnw.cmd -B -ntp "-Dtest=WebmailTest,FoundationTest" test
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,FoundationTest" test
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs backend/pom.xml
git diff --cached --stat
git diff --cached --check
git commit -m "feat: bind bounded private mail storage to the verified claim"
git status --short --branch
```

See [checkpoint 6.1](WEBMAIL.md#61-own-a-private-mailbox) for the expected outcome and recovery notes.

### Checkpoint 6.2

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,FoundationTest" test
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: reserve and verify private mail forwarding routes"
git status --short --branch
```

See [checkpoint 6.2](WEBMAIL.md#62-verify-forwarding) for the expected outcome and recovery notes.

### Checkpoint 6.3

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,FoundationTest" test
Set-Location ..
node --test --test-isolation=none infra/email-worker/worker.test.mjs
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs infra/email-worker infra/nginx.conf.template .github/workflows/ci.yml
git diff --cached --stat
git diff --cached --check
git commit -m "feat: authenticate and bind inbound Worker events to live mail routes"
git status --short --branch
```

See [checkpoint 6.3](WEBMAIL.md#63-authenticate-the-worker) for the expected outcome and recovery notes.

### Checkpoint 6.4

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,FoundationTest" test
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs
git diff --cached --stat
git diff --cached --check
git commit -m "feat: extract safe bounded text from incoming MIME"
git status --short --branch
```

See [checkpoint 6.4](WEBMAIL.md#64-parse-bounded-mime) for the expected outcome and recovery notes.

### Checkpoint 6.5

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,FoundationTest" test
Set-Location ..
node --test --test-isolation=none infra/email-worker/worker.test.mjs
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs infra/email-worker
git diff --cached --stat
git diff --cached --check
git commit -m "feat: coordinate private forwarding and recover missing reports"
git status --short --branch
```

See [checkpoint 6.5](WEBMAIL.md#65-forward-once-per-decision) for the expected outcome and recovery notes.

### Checkpoint 6.6

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,FoundationTest" package
Set-Location ..
# Restart the backend with this package as in section 3. Keep the Angular server running.
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/features/mail e2e/webmail.lab.ts playwright.config.ts
npm.cmd run lint
$env:MAIL_LAB = 'true'
npm.cmd run e2e
Remove-Item Env:MAIL_LAB
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features frontend/e2e/webmail.lab.ts frontend/playwright.config.ts infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: manage private mail and verified forwarding in the dashboard"
git status --short --branch
```

See [checkpoint 6.6](WEBMAIL.md#66-read-private-messages) for the expected outcome and recovery notes.

### Checkpoint 6.7

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,FoundationTest" test
Set-Location ..
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/features/mail e2e/webmail.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features/mail infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: validate and review private one-recipient messages and replies"
git status --short --branch
```

See [checkpoint 6.7](WEBMAIL.md#67-review-a-recipient) for the expected outcome and recovery notes.

### Checkpoint 6.8

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,FoundationTest" test
Set-Location ..
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/features/mail e2e/webmail.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: reserve durable idempotent mail jobs within independent quotas"
git status --short --branch
```

See [checkpoint 6.8](WEBMAIL.md#68-reserve-a-send) for the expected outcome and recovery notes.

### Checkpoint 6.9

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,FoundationTest" package
Set-Location ..
# Restart the local backend with the new package. Keep the Angular server running.
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/features/mail e2e/webmail.lab.ts playwright.config.ts
npm.cmd run lint
$env:MAIL_LAB = 'true'
npm.cmd run e2e
Remove-Item Env:MAIL_LAB
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features/mail frontend/e2e/webmail.lab.ts .env.example .env.secrets.example
git diff --cached --stat
git diff --cached --check
git commit -m "feat: reconcile bounded webmail delivery through local and gated SMTP adapters"
git status --short --branch
```

See [checkpoint 6.9](WEBMAIL.md#69-reconcile-relay-outcomes) for the expected outcome and recovery notes.

### Checkpoint 6.10

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
Set-Location ..
# Restart Spring with this JAR as in section 3. Leave Angular running on 4200.
node --test --test-isolation=none infra/scripts/local.test.mjs infra/email-worker/worker.test.mjs
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/features/mail e2e/webmail.lab.ts playwright.config.ts
npm.cmd run format:check
npm.cmd run lint
npm.cmd run test:ci
npm.cmd run build
$env:EDGE_BROWSER = 'true'
Start-Sleep -Seconds (62 - (Get-Date).Second)
npm.cmd run e2e
# Give the signup and mail exercise its own rate window.
Start-Sleep -Seconds (62 - (Get-Date).Second)
$env:MAIL_LAB = 'true'
npm.cmd run e2e
Remove-Item Env:MAIL_LAB
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features frontend/e2e/webmail.lab.ts infra/nginx.conf.template README.md
git diff --cached --stat
git diff --cached --check
git commit -m "feat: revoke mail on withdrawal and permanently retire activated names"
git status --short --branch
```

See [checkpoint 6.10](WEBMAIL.md#610-retire-a-mail-name) for the expected outcome and recovery notes.

### Gateway and recovery

Use only a local installation with synthetic data. Start the [native gateway](#native-wildcard-check) using its first code block. Skip its separate handles exercise for this check. Start from the root with section 2 tools. The Playwright test reads synthetic verification links directly through the loopback helper, independently of Nginx. Stop that gateway using the final block of the same section.

```powershell
Set-Location frontend
$env:TEST_GATEWAY = 'true'
$env:EDGE_BROWSER = 'true'
Start-Sleep -Seconds (62 - (Get-Date).Second)
npm.cmd run e2e
Start-Sleep -Seconds (62 - (Get-Date).Second)
$env:MAIL_LAB = 'true'
npm.cmd run e2e
Remove-Item Env:TEST_GATEWAY, Env:MAIL_LAB
Set-Location ..
```

Expect three gateway checks and three intentional native-only skips in the standard suite. The additional webmail exercise passes through the gateway with browser cookies and CSRF. If session setup fails, check for HTTP 429 without printing cookies. Wait for the server's indicated delay before another run. The full suite and mailbox signup share request and verification budgets. Leave limits in place.

```powershell
curl.exe -sS -D - -o NUL http://127.0.0.1:4200/api/v1/auth/csrf | Select-String 'HTTP/|Retry-After'
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=WebmailTest,CloudflareRoutingTest,FoundationTest,DnsFlowTest" test
Set-Location ..
```

The focused tests simulate provider outages and pending cleanup. The [operator guide](OPERATIONS.md#webmail-operator-checks) lists credentials and trials still required. No SMTP submission, DNS change or deployment is part of this lab.

## 13. Phase 7 MCP lab

Read [the lessons](MCP.md). From the root, use sections 2 and 3 and the disposable PostgreSQL instance. Check each result for zero failures and review the working diff and untracked files before staging. The Git commands record local history. Stop for unrelated changes and never replay existing commits. These steps do not push or enable providers.

### Run the complete demonstration

Use three terminals with the repository as the current folder. Follow sections 2 and 3 for the Windows toolchain, native PostgreSQL, backend build and launch. Start Angular in the second terminal as in section 4. After proxy changes, restart Angular once. The local issuer must be exactly `http://127.0.0.1:4200`. Neither localhost nor the separate Nginx preview is the registered issuer. The first start generates two private test files under `.local`. Do not display or commit them. This lab does not need Docker, hosted PostgreSQL, model credits or provider keys.

In the third terminal, load the environment from section 2. Install the pinned [Inspector](https://github.com/modelcontextprotocol/inspector) once into the ignored local folder. A fresh npm cache needs network access for this installation. Run the browser test in its own rate window. Use disposable local data. Each run registers a synthetic account, reserves a fresh name and queues simulated DNS. It disconnects the client and leaves the synthetic account in the development database. The automated backend tests use a separate disposable database.

```powershell
npm.cmd install --prefix .local/mcp-inspector --ignore-scripts --no-audit --no-fund --save-exact @modelcontextprotocol/inspector@2.20.0
if ($LASTEXITCODE) { throw 'Inspector installation failed' }
$metadata = Invoke-RestMethod 'http://127.0.0.1:4200/.well-known/oauth-protected-resource/mcp'
if ($metadata.resource -ne 'http://127.0.0.1:4200/mcp') { throw 'Check the native backend and restart the Angular proxy' }
Push-Location frontend
try {
  $env:EDGE_BROWSER = 'true'
  $env:MCP_LAB = 'true'
  Start-Sleep -Seconds (62 - (Get-Date).Second)
  npm.cmd run e2e
  if ($LASTEXITCODE) { throw 'Check the failing browser step' }
} finally {
  Remove-Item Env:MCP_LAB -ErrorAction SilentlyContinue
  Pop-Location
}
```

Expect one passing test. The [lab source](../frontend/e2e/mcp.lab.ts) uses the real signup and consent pages. Playwright intercepts the loopback callback, then Node authenticates the registered client. Inspector reads a fresh private config for each command. The test removes each file after the command. If the run is interrupted, disconnect the affected grant in Settings and remove only that interrupted test's private file. Keep recordings, traces, raw request headers and callback URLs private.

For HTTP 429, wait for the next allowance before a fresh run. A 401 after disconnect and the Inspector's `auth_required` are expected. An earlier 401 calls for checking the issuer, exact resource and grant status. Review [the operator checklist](OPERATIONS.md#36-mcp-authorization) before any external integration.

### Checkpoint 7.1

```powershell
git switch -c feature/authenticated-mcp
Set-Location backend
.\mvnw.cmd -B -ntp compile
.\mvnw.cmd -o -B -ntp "-Dtest=McpTest,FoundationTest" test
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs backend/pom.xml infra/scripts/local.mjs infra/nginx.conf.template frontend/proxy.conf.json
git diff --cached --stat
git diff --cached --check
git commit -m "feat: protect the stateless Spring AI transport and expose resource discovery"
git status --short --branch
```

See [checkpoint 7.1](MCP.md#71-authenticate-every-request) for the expected outcome and recovery notes.

### Checkpoint 7.2

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=McpTest,FoundationTest" test
Set-Location ..
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account
npm.cmd run lint
npm.cmd run build
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features/account infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: require explicit consent and PKCE for revocable MCP grants"
git status --short --branch
```

See [checkpoint 7.2](MCP.md#72-approve-a-client) for the expected outcome and recovery notes.

### Checkpoint 7.3

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=McpTest,FoundationTest" test
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs
git diff --cached --stat
git diff --cached --check
git commit -m "feat: expose scoped website status and handle availability through MCP"
git status --short --branch
```

See [checkpoint 7.3](MCP.md#73-read-website-status) for the expected outcome and recovery notes.

### Checkpoint 7.4

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=McpTest,FoundationTest,ClaimTest" test
Set-Location ..
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account
npm.cmd run lint
npm.cmd run build
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features/account
git diff --cached --stat
git diff --cached --check
git commit -m "feat: reserve unpublished handles through the shared scoped claim service"
git status --short --branch
```

See [checkpoint 7.4](MCP.md#74-reserve-a-name) for the expected outcome and recovery notes.

### Checkpoint 7.5

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=McpTest,FoundationTest,DnsFlowTest" test
Set-Location ..
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account
npm.cmd run lint
npm.cmd run build
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features/account infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: require exact owner approval of short-lived MCP DNS proposals"
git status --short --branch
```

See [checkpoint 7.5](MCP.md#75-review-a-dns-proposal) for the expected outcome and recovery notes.

### Checkpoint 7.6

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
Set-Location ..
# Restart the backend using section 3 and Angular using section 4. Use separate terminals.
node --test --test-isolation=none infra/scripts/local.test.mjs infra/email-worker/worker.test.mjs
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account e2e/mcp.lab.ts playwright.config.ts
npm.cmd run format:check
npm.cmd run lint
npm.cmd run test:ci
npm.cmd run build
$env:EDGE_BROWSER = 'true'
Start-Sleep -Seconds (62 - (Get-Date).Second)
npm.cmd run e2e
Set-Location ..
# Run the complete demonstration above in its own rate window.
# For the local gateway, use the native wildcard check to start it and stop it afterward.
Set-Location frontend
try {
  $env:TEST_GATEWAY = 'true'
  npm.cmd run e2e
} finally {
  Remove-Item Env:TEST_GATEWAY -ErrorAction SilentlyContinue
  Set-Location ..
}
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features/account frontend/e2e/mcp.lab.ts frontend/playwright.config.ts infra/nginx.conf.template infra/scripts/local.mjs README.md .env.example .env.secrets.example
git diff --cached --stat
git diff --cached --check
git commit -m "feat: verify scoped MCP connections and disconnect with the official Inspector"
git status --short --branch
```

See [checkpoint 7.6](MCP.md#76-verify-and-disconnect) for the expected outcome and recovery notes.

## 14. Operations lab

Use the prepared PowerShell environment in sections 2 and 3. The database tests use disposable PostgreSQL. Read each result before continuing. The Git commands below record the checkpoint history only. Review changes before staging, stop for unrelated work and never replay commits. They create local history only.

### Checkpoint 8.1

[Lesson](OPERATIONS-LAB.md#81-review-reported-handles)

```powershell
git switch -c feature/operational-preparation
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=SafetyTest,DnsFlowTest,FoundationTest" test
Set-Location ..
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/app.html
npm.cmd run lint
npm.cmd run build
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app infra/nginx.conf.template infra/scripts/admin.sql
git diff --cached --stat
git diff --cached --check
git commit -m "feat: protect moderation and restore reported handles after verified cleanup"
git status --short --branch
```

### Checkpoint 8.2

[Lesson](OPERATIONS-LAB.md#82-export-and-erase-an-account)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
Set-Location ..
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/app.html e2e/safety.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
Set-Location ..
# Restart Spring from section 3 after building the JAR. Use a disposable local account.
Set-Location frontend
$env:EDGE_BROWSER='true'
$env:SAFETY_LAB='true'
try { npm.cmd run e2e } finally { Remove-Item Env:SAFETY_LAB }
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app frontend/e2e/safety.lab.ts frontend/playwright.config.ts infra/nginx.conf.template infra/scripts/ledger.sql infra/scripts/replay.sql
git diff --cached --stat
git diff --cached --check
git commit -m "feat: export owner data and erase accounts with durable recovery markers"
git status --short --branch
```

### Checkpoint 8.3

[Lesson](OPERATIONS-LAB.md#83-operating-limits-and-alerts)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
Set-Location ..
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account src/app/app.html
npm.cmd run lint
npm.cmd run build
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- backend/src docs frontend/src/app/features/account infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: expose private operational alerts and pause admissions without blocking cleanup"
git status --short --branch
```

### Checkpoint 8.4

[Lesson](OPERATIONS-LAB.md#84-rehearse-encrypted-recovery)

```powershell
# One-time Windows setup from the repository root. Obtain the EDB PostgreSQL 18.7 archive from the official binaries page.
$ErrorActionPreference='Stop'
$zip='.local/pg-client-18.7.zip'
if (!(Test-Path $zip)) { curl.exe --fail --silent --show-error --max-time 180 --retry 2 https://get.enterprisedb.com/postgresql/postgresql-18.7-1-windows-x64-binaries.zip -o $zip }
if ((Get-FileHash -Algorithm SHA256 -LiteralPath $zip).Hash -ne 'ead0bbc27fb678fa24dcf86b738981323042abd073c744103bf7f3aed23f9a33') {throw 'Archive mismatch'}
New-Item -ItemType Directory .local/pg-client -Force | Out-Null
tar.exe -xf $zip -C .local/pg-client pgsql/bin/pg_dump.exe pgsql/bin/pg_restore.exe pgsql/bin/psql.exe pgsql/bin/createdb.exe "pgsql/bin/*.dll"
if ($LASTEXITCODE) {throw 'Extraction failed'}
.local\pg-client\pgsql\bin\pg_dump.exe --version
.local\pg-client\pgsql\bin\pg_restore.exe --version
# Git for Windows includes Bash and GnuPG. Use the local test credentials only.
$env:PATH="$root\.local\pg-client\pgsql\bin;C:\Program Files\Git\usr\bin;$env:PATH"
$env:PGDATABASE="madethis_test"
$env:PGHOST="127.0.0.1"
$env:PGUSER="madethis_local"
$env:PGPORT="55438"
$env:PGPASSWORD="local_demo_only"

try {
  & 'C:\Program Files\Git\bin\bash.exe' infra/scripts/rehearse-recovery.sh
  if ($LASTEXITCODE) { throw 'Read the failing recovery step before retrying' }
} finally { Remove-Item Env:PGPASSWORD }
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs infra/scripts/backup.sh infra/scripts/restore.sh infra/scripts/rehearse-recovery.sh
git update-index --chmod=+x -- infra/scripts/backup.sh infra/scripts/restore.sh infra/scripts/rehearse-recovery.sh
git diff --cached --stat
git diff --cached --check
git commit -m "feat: rehearse encrypted backup, restricted recovery and verified retention"
git status --short --branch
```

### Checkpoint 8.5

[Lesson](OPERATIONS-LAB.md#85-rehearse-a-closed-release)

```powershell
# Use the tools in sections 2–4 and a fresh test database. Start the local preview for Playwright.
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
if ($LASTEXITCODE) {throw 'Backend verification failed'}
Set-Location ../frontend
foreach ($check in 'format:check','lint','test:ci','build','e2e') {
  npm.cmd run $check
  if ($LASTEXITCODE) {throw "Failed $check"}
}
Set-Location ..
node --test --test-isolation=none infra/scripts/local.test.mjs infra/email-worker/worker.test.mjs
node --check infra/scripts/deploy.mjs
# Use the PostgreSQL 18 client from 8.4, the native Nginx from the wildcard check and Compose v2.40.3.
# The standalone Compose program only validates configuration. No Docker daemon is required for this exercise.
if (!(Test-Path -LiteralPath .local/docker-compose.exe)) {
  curl.exe -fsSL --max-time 120 https://github.com/docker/compose/releases/download/v2.40.3/docker-compose-windows-x86_64.exe -o .local/docker-compose.exe
  if ($LASTEXITCODE) {throw 'Compose download failed'}
}
if ((Get-FileHash -LiteralPath .local/docker-compose.exe -Algorithm SHA256).Hash -ne '4c864dd7f879dd40366e087e68a8a02cbcf018be0128867b13369898e67e1532') {throw 'Unexpected Compose binary'}
$env:PATH="$root\.local\pg-client\pgsql\bin;C:\Program Files\Git\usr\bin;$env:PATH"
$env:PGDATABASE="madethis_test"
$env:PGHOST="127.0.0.1"
$env:PGUSER="madethis_local"
$env:PGPORT="55438"
$env:PGPASSWORD="local_demo_only"
$env:NGINX_BIN="$root\.local\nginx-test\nginx-1.30.2\nginx.exe"
$env:COMPOSE_BIN="$root\.local\docker-compose.exe"
try {
  & 'C:\Program Files\Git\bin\bash.exe' -n infra/scripts/deploy.sh
  if ($LASTEXITCODE) { throw 'Invalid deployment script' }
  & 'C:\Program Files\Git\bin\bash.exe' infra/scripts/rehearse-recovery.sh
  if ($LASTEXITCODE) { throw 'Recovery drill failed' }
  node infra/scripts/rehearse-release.mjs
  if ($LASTEXITCODE) { throw 'Release drill failed' }
} finally { Remove-Item Env:PGPASSWORD }
# The first run downloads public layers with no registry login. Use --offline afterwards.
# The Windows archive builder uses GNU tar from Git for Windows, not the system tar.
$regctl='.local/regctl.exe'
if (!(Test-Path -LiteralPath $regctl)) {
  curl.exe -fsSL --max-time 60 https://github.com/regclient/regclient/releases/download/v0.12.0/regctl-windows-amd64.exe -o $regctl
  if ($LASTEXITCODE) {throw 'Download failed'}
}
if ((Get-FileHash -LiteralPath $regctl -Algorithm SHA256).Hash -ne 'ce7eade7d92ffe64ebf1d33fc209fd7c097f2bf9da392b48d68b2c8487166bea') {throw 'Unexpected regctl binary'}
$env:REGCTL_CONFIG="$(Get-Location)\.local\regctl.json"
$env:DOCKER_CONFIG="$(Get-Location)\.local\empty-docker"
$env:PATH="$root\.local;C:\Program Files\Git\usr\bin;$env:PATH"
node infra/scripts/images.mjs
if ($LASTEXITCODE) {throw 'ARM64 archive build failed'}
# Verify every image descriptor and layer digest, then check architecture and application permissions.
Get-ChildItem .local/images/*.tar | Select-Object Name,Length
foreach ($service in 'backend','renderer','gateway','db') {
  $prefix=".local/images/$service/blobs/sha256"
  $index=Get-Content ".local/images/$service/index.json" -Raw | ConvertFrom-Json
  $tag = if ($service -eq 'db') {'base'} else {'release'}
  $image=$index.manifests | Where-Object {$_.annotations.'org.opencontainers.image.ref.name' -eq $tag}
  $manifest=Get-Content "$prefix/$($image.digest.Substring(7))" -Raw | ConvertFrom-Json
  foreach ($entry in @($image, $manifest.config) + $manifest.layers) {
    $key=$entry.digest.Substring(7)
    if ((Get-FileHash -LiteralPath "$prefix/$key" -Algorithm SHA256).Hash -ne $key) {throw 'Image checksum mismatch'}
  }
  $config=Get-Content "$prefix/$($manifest.config.digest.Substring(7))" -Raw | ConvertFrom-Json
  if ($config.os -ne 'linux' -or $config.architecture -ne 'arm64') {throw 'Unexpected architecture'}
  if ($service -ne 'db') {
    $contents=tar.exe -tvf "$prefix/$($manifest.layers[-1].digest.Substring(7))"
    if ($LASTEXITCODE -or ($contents | Where-Object {$_ -notmatch '^(drwxr-xr-x|-rw-r--r--)'})) {throw 'Review image permissions'}
  }
  Write-Output "$service verified"
}
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- README.md backend/src/main/java/org/madethis/platform/PlatformApplication.java docs infra/compose.yml infra/frontend.Dockerfile infra/release.yml infra/scripts
git update-index --chmod=+x -- infra/scripts/deploy.sh
git diff --cached --stat
git diff --cached --check
git commit -m "feat: prepare pinned ARM64 releases and rehearse migration failure, rollback and rebranding"
git status --short --branch
```

## 15. CV editor

Use the prepared PowerShell tools, test database and preview in sections 2–4. Run from the repository root. Git lines are a historical record, never a request to repeat a push. Only stage files you reviewed. A failed test or unexpected branch means stop and investigate. Each commit records one checkpoint locally.

### Publishing the earlier phase commits

The owner authorized publishing the 35 pending commits through Phase 8.5. [GitHub run 51912519762](https://github.com/IttehadT/madethis/actions/runs/51912519762) passed for [4ef83bd](https://github.com/IttehadT/madethis/commit/4ef83bd732a4ccdc04f229f9ff179d0f6c53d78b). The refspec before the colon selects the local branch. The destination after it updates GitHub main. Git refuses a divergent history. Compare the server hash before advancing local main with `--ff-only`. The new editor branch starts at the same commit.

```powershell
git ls-remote --heads origin
git rev-list --count origin/main..HEAD
git diff --check origin/main..HEAD
$ErrorActionPreference='Stop'
$release = git rev-parse feature/operational-preparation
if ($release -notlike '4ef83bd*' -or (git status --porcelain)) {throw 'Review the selected commit'}
git merge-base --is-ancestor main $release
if ($LASTEXITCODE) {throw 'Unexpected divergence'}
git push origin feature/operational-preparation:refs/heads/main
if ($LASTEXITCODE) {exit $LASTEXITCODE}
$remote = git ls-remote --heads origin main
if (($remote -split '\s+')[0] -ne $release) {throw 'Unexpected remote tip'}
$remote
git switch main
if ($LASTEXITCODE) {exit $LASTEXITCODE}
git merge --ff-only --quiet feature/operational-preparation
if ($LASTEXITCODE) {exit $LASTEXITCODE}
git switch -c feature/cv-editor
git status --short --branch
```

### Checkpoint 3.1

[Lesson](CV.md#31-store-a-private-draft)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest,FoundationTest" test
Set-Location ../frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv
npm.cmd run lint
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs backend/src frontend/src/app/features/cv infra/scripts/runtime.sql
git diff --cached --stat
git diff --cached --check
git commit -m "feat: validate versioned private CV documents and store one draft per owner"
git status --short --branch
```

### Checkpoint 3.2

[Lesson](CV.md#32-protect-saves-across-clients)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest" test
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest,McpTest,FoundationTest" verify
Set-Location ../frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/account/account.html e2e/mcp.lab.ts
npm.cmd run lint
npm.cmd run build
Set-Location ..
# Restart the local backend as in section 3 to apply V22 and V23.
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs backend/src frontend/e2e/mcp.lab.ts frontend/src/app/features/account/account.html infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: share revision-checked private CV saves between sessions and consented MCP clients"
git status --short --branch
```

### Checkpoint 3.3

[Lesson](CV.md#33-edit-and-preview)

```powershell
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv e2e/cv.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
$env:CV_LAB='true'
try { npm.cmd run e2e } finally { Remove-Item Env:CV_LAB }
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs frontend/src frontend/e2e/cv.lab.ts frontend/playwright.config.ts
git diff --cached --stat
git diff --cached --check
git commit -m "feat: edit private CV details with a responsive live preview"
git status --short --branch
```

### Checkpoint 3.4

[Lesson](CV.md#34-organize-repeated-sections)

```powershell
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv e2e/cv.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
$env:CV_LAB='true'
try { npm.cmd run e2e } finally { Remove-Item Env:CV_LAB }
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs frontend/src frontend/e2e/cv.lab.ts
git diff --cached --stat
git diff --cached --check
git commit -m "feat: edit and reorder structured CV sections, links and achievements"
git status --short --branch
```

### Checkpoint 3.5

[Lesson](CV.md#35-save-without-losing-edits)

```powershell
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv e2e/cv.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
$env:CV_LAB='true'
try { npm.cmd run e2e } finally { Remove-Item Env:CV_LAB }
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs frontend/src frontend/e2e/cv.lab.ts
git diff --cached --stat
git diff --cached --check
git commit -m "feat: serialize debounced CV saves and recover from offline edits"
git status --short --branch
```

### Checkpoint 3.6

[Lesson](CV.md#36-compare-two-revisions)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest,McpTest" test
Set-Location ..
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv e2e/cv.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
$env:CV_LAB='true'
try { npm.cmd run e2e } finally { Remove-Item Env:CV_LAB }
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs frontend/src frontend/e2e/cv.lab.ts backend/src/test/java/org/madethis/platform/mcp/McpTest.java
git diff --cached --stat
git diff --cached --check
git commit -m "feat: review and merge conflicting browser and MCP draft revisions"
git status --short --branch
```

### Checkpoint 3.7

[Lesson](CV.md#37-protect-private-photos)

```powershell
Set-Location backend
.\mvnw.cmd -B -ntp compile
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest,SafetyTest,FoundationTest" verify
Set-Location ..
# Restart Spring as in section 3, then use the preview and test environment.
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv e2e/cv.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
$env:CV_LAB='true'
try { npm.cmd run e2e } finally { Remove-Item Env:CV_LAB }
Set-Location ..
# Run the recovery and release rehearsals with the isolated configuration in 8.4 and 8.5.
git diff --check
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs .gitignore backend/pom.xml backend/src frontend/src frontend/e2e/cv.lab.ts infra
git diff --cached --stat
git diff --cached --check
git commit -m "feat: keep processed CV photos private through upload, account erasure and recovery"
git status --short --branch
```

### Checkpoint 3.8

[Lesson](CV.md#38-switch-cv-themes)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest,McpTest" verify
Set-Location ..
# Restart the Spring preview, then use the local client from section 13.
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv e2e/cv.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
$env:CV_LAB='true'
try { npm.cmd run e2e } finally { Remove-Item Env:CV_LAB }
Set-Location ..
Set-Location frontend
npm.cmd run format:check
npm.cmd run lint
Start-Sleep -Seconds (62 - (Get-Date).Second)
$env:MCP_LAB='true'
try { npm.cmd run e2e } finally { Remove-Item Env:MCP_LAB }
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs backend/src frontend/src frontend/e2e/cv.lab.ts frontend/e2e/mcp.lab.ts
git diff --cached --stat
git diff --cached --check
git commit -m "feat: render four CV themes and share supported choices with MCP clients"
git status --short --branch
```

### Checkpoint 3.9

[Lesson](CV.md#39-print-a-private-cv)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
if ($LASTEXITCODE) {throw 'Inspect the backend test results'}
Set-Location ..
node --test infra/scripts/local.test.mjs infra/email-worker/worker.test.mjs
if ($LASTEXITCODE) {throw 'Node tests failed'}
# Use the verified standalone Compose from 8.5 when the Docker CLI is absent.
@'
import {localSettings} from './infra/scripts/local.mjs';
import {execFileSync} from 'node:child_process';
const env = {...process.env,...localSettings()};
env.DB_NAME=env.DB_URL.split('/').at(-1);
execFileSync('.local/docker-compose.exe',['-f','infra/compose.yml','config','--quiet'],{env,stdio:'inherit'});
console.log('Validated the local Compose file.');
'@ | node --input-type=module -
if ($LASTEXITCODE) {throw 'Local Compose configuration failed'}
# Start or reuse the native preview as in section 3. Pause between rate-limited browser labs.
Start-Sleep -Seconds (62 - (Get-Date).Second)
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv e2e/cv.lab.ts playwright.config.ts
npm.cmd run lint
npm.cmd run build
$env:CV_LAB='true'
try { npm.cmd run e2e } finally { Remove-Item Env:CV_LAB }
Set-Location ..
# Optional independent text and geometry check using the lab's Python 3.11 and PyMuPDF 1.28.2.
@'
from pathlib import Path
import pymupdf as pdf

# Inspect only the generated sample documents. No personal documents are opened.
for label in ['a4', 'letter-modern', 'letter-classic', 'letter-editorial', 'letter-compact']:
    with pdf.open(Path('.local') / ('cv-' + label + '.pdf')) as doc:
        pages = [' '.join(p.get_text().split()) for p in doc]
        text = ' '.join(pages)
        assert all(pages), 'unexpected blank page'
        assert all(v in text for v in ['Samira A. Khan','Course planner','Community mentor','Delta College'])
        assert not any(v in text for v in ['Print / PDF','CV editor','Save draft','Account','Private preview','How it works'])
        assert [a.get('uri') for p in doc for a in p.get_links()] == ['https://example.org/']
        assert doc[0].get_image_info(), 'missing portrait'
        for page in doc:
            for x, y, right, bottom, *_ in page.get_text('words'):
                assert 40 <= x < right <= page.rect.width-40 and 40 <= y < bottom <= page.rect.height-40
            # All vector text uses a neutral ink even without background printing.
            for block in page.get_text('dict',flags=0)['blocks']:
                for line in block.get('lines',[]):
                    for span in line['spans']:
                        assert span['color'] % 0x010101 == 0
        if label != 'a4':
            assert 'W'*420 in text.replace(' ',''), 'wrapped word lost text'
            for i in range(1,7):
                assert any(f'Workshop {i}' in p and f'End of workshop {i}' in p for p in pages)
        print(label,len(doc),'page(s), selectable text, margins, links and page breaks passed')
'@ | py.exe -
if ($LASTEXITCODE) {throw 'PDF content check failed'}
Set-Location frontend
npm.cmd run format:check
npm.cmd run lint
npm.cmd run test:ci
npm.cmd run build
Start-Sleep -Seconds (62 - (Get-Date).Second)
npm.cmd run e2e
Set-Location ..
# Use the native Nginx folder prepared in section 10 and a fresh per-minute request window.
Start-Sleep -Seconds (62 - (Get-Date).Second)
@'
import {localSettings} from './infra/scripts/local.mjs';
import {readFileSync,writeFileSync} from 'node:fs';
const root=process.cwd().replaceAll('\\','/');
const server=readFileSync('infra/nginx.conf.template','utf8')
  .replaceAll('${BASE_DOMAIN}',localSettings().BASE_DOMAIN)
  .replaceAll('listen 8080','listen 127.0.0.1:8080')
  .replaceAll('http://renderer:4000','http://127.0.0.1:4000')
  .replaceAll('http://backend:8081','http://127.0.0.1:8081')
  .replaceAll('/usr/share/nginx/html',root+'/frontend/dist/madethis/browser');
writeFileSync('.local/nginx-test/nginx-1.30.2/conf/webmail.conf','pid logs/webmail.pid; events {} http { include mime.types;\n'+server+'\n}');
'@ | node --input-type=module
if ($LASTEXITCODE -ne 0) {throw 'Nginx preparation failed'}
$dir = "$root\.local\nginx-test\nginx-1.30.2"
Set-Location $dir
.\nginx.exe -t -c conf/webmail.conf
if ($LASTEXITCODE -ne 0) { throw 'Nginx configuration failed' }
if (((Test-Path logs/webmail.pid) -and (Get-Item logs/webmail.pid).Length -gt 0) -or (netstat -ano -p TCP | Select-String ':8080\s+\S+\s+LISTENING')) {throw 'Port or temporary gateway already in use'}
$gateway = Start-Process -FilePath "$dir\nginx.exe" -ArgumentList '-c','conf/webmail.conf' -WorkingDirectory $dir -WindowStyle Hidden -PassThru
try {
  Start-Sleep -Milliseconds 850
  if($gateway.HasExited) {throw "Temporary gateway did not start"}
  curl.exe -sS -H 'Host: unknown.test' -o NUL -w 'host %{http_code}\n' http://127.0.0.1:8080/
  curl.exe -sS -o NUL -w 'health %{http_code}\n' http://127.0.0.1:8080/actuator/health
  curl.exe -sS -o NUL -w 'private actions %{http_code}\n' http://127.0.0.1:8080/api/v1/me/connections/actions
  curl.exe -sS -o NUL -w 'non-issuer mcp %{http_code}\n' http://127.0.0.1:8080/mcp
  $env:TEST_GATEWAY = 'true'
  $env:EDGE_BROWSER = 'true'
  Set-Location "$root\frontend"
  npm.cmd run e2e
  if ($LASTEXITCODE -ne 0) { throw 'Gateway browser tests failed' }
} finally {
  Remove-Item Env:TEST_GATEWAY -ErrorAction SilentlyContinue
  Set-Location $dir
  if ((Test-Path logs/webmail.pid) -and ([int] (Get-Content logs/webmail.pid -First 1) -eq $gateway.Id)) {.\nginx.exe -c conf/webmail.conf -s quit}
}
Set-Location $root
git ls-remote --heads origin refs/heads/main
git rev-list --count 4ab8f58..origin/main
git rev-parse origin/main
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs README.md frontend/src frontend/e2e/cv.lab.ts
git diff --cached --stat
git diff --cached --check
git commit -m "feat: print private CV previews on A4 or Letter and verify multi-page PDFs"
git status --short --branch
```
### Checking the logout response

From the repository root, use the native preview and section 2 tools. The Java tests use a controlled clock to verify the boundary. The normal browser test expects the original logout responses to be 403 without proof and 303 with proof. It also checks that the browser follows the redirect home and removes the cookie. Playwright reports only the numeric status and any numeric retry delay for these requests. The formatting command rewrites this one test file. Run the gateway block in [checkpoint 3.9](#checkpoint-39) in a fresh request window.

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=BrowserSessionTest" test
if ($LASTEXITCODE) {throw 'Inspect the session tests'}
Set-Location ..\frontend
.\node_modules\.bin\prettier.cmd --write e2e/session.spec.ts
npm.cmd run format:check
npm.cmd run lint
npm.cmd run e2e -- session.spec.ts
Set-Location ..
```

**Optional negative control, executed locally.** This deliberately spends the local minute's session allowance. Run it only on an idle disposable preview after the minute changes. Expect one failing test reporting 403 followed by 429 with a retry delay. Never aim it at a shared or live service. Wait for the indicated delay, then repeat the normal check. Keep the quota and the redirect assertion intact.

```powershell
# Only run this negative control on the private preview with no other active lab.
if ((Get-Date).Second -gt 37) { Start-Sleep -Seconds (62 - (Get-Date).Second) }
@'
for (let i=0; i<57; i++) {
  const response=await fetch('http://127.0.0.1:4200/api/v1/auth/me');
  await response.body?.cancel();
  if(response.status!==403)throw new Error('Unexpected local session state: '+response.status);
}
console.log('57 anonymous checks completed.');
'@ | node --input-type=module -
if ($LASTEXITCODE) { throw 'Check the local session lab' }
Set-Location frontend
npm.cmd run e2e -- session.spec.ts
# Read the deliberately failing test report before proceeding.
Set-Location ..
```

The following local history records the reviewed paths. Check the branch and working tree before staging. Only commit when the normal tests pass and only these intended paths are present. A review failure means stop and inspect the diff. These commands leave GitHub unchanged.

```powershell
git status --short --branch
git diff --stat
git diff -- frontend/e2e/session.spec.ts
git diff --check
git add -- frontend/e2e/session.spec.ts docs/BUILD.md docs/CV.md docs/README.md
git diff --cached --stat
git diff --cached --check
git commit -m "test: distinguish throttled session requests from logout redirects"
git status --short --branch
```

## 16. Publishing

This is the local PowerShell work record. Start from the repository root with the tools in section 2 and the disposable database and preview in sections 3–4. Restart the packaged backend after a new Maven build. Use a fresh request window for each browser lab. The local Git commands show which paths were staged. Inspect the diff and branch before using them. Stop on unexpected changes or failures. Commit and branch creation are history, never instructions to repeat them or to publish the branch.

### Checkpoint 4.1

[Review visible fields](PUBLISHING.md#41-review-visible-fields)

```powershell
git switch -c feature/cv-publishing
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest,FoundationTest" verify
Set-Location ..
# Restart Spring from section 3 in its own terminal before using the lab.
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv playwright.config.ts e2e/share.lab.ts src/app/features/account/account-api.ts
npm.cmd run lint
npm.cmd run build
$env:SHARE_LAB="true"
try { npm.cmd run e2e } finally { Remove-Item Env:SHARE_LAB }
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs backend/src frontend/src frontend/e2e/share.lab.ts frontend/playwright.config.ts infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: preview explicitly selected saved CV fields before consent"
git status --short --branch
```

### Checkpoint 4.2

[Publish a saved revision](PUBLISHING.md#42-publish-a-saved-revision)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest,FoundationTest,ClaimTest,DnsFlowTest" verify
Set-Location ..
# Restart Spring from section 3 in its own terminal before using the lab.
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv playwright.config.ts e2e/share.lab.ts src/app/features/account/domain-settings.ts src/app/features/account/domain-settings.html src/app/features/account/handle-dashboard.html
npm.cmd run lint
npm.cmd run build
$env:SHARE_LAB="true"
try { npm.cmd run e2e } finally { Remove-Item Env:SHARE_LAB }
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs backend/src frontend/src frontend/e2e/share.lab.ts infra
git diff --cached --stat
git diff --cached --check
git commit -m "feat: publish an approved revision and withdraw it on website changes"
git status --short --branch
```

### Checkpoint 4.3

[Protect public reads](PUBLISHING.md#43-protect-public-reads)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest,FoundationTest,ClaimTest,BrowserSessionTest" verify
Set-Location ..

git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs backend/src infra/nginx.conf.template
git diff --cached --stat
git diff --cached --check
git commit -m "feat: bind anonymous content and portraits to the active website"
git status --short --branch
```

### Checkpoint 4.4

[Render the approved website](PUBLISHING.md#44-render-the-approved-website)

```powershell
Set-Location frontend
npm.cmd install --save-exact --ignore-scripts --no-audit --no-fund --fetch-retries=1 --fetch-timeout=25000 @angular/platform-server@22.3.4
if ($LASTEXITCODE) {exit $LASTEXITCODE}
npm.cmd install --save-dev --save-exact --ignore-scripts --no-audit --no-fund --fetch-retries=1 --fetch-timeout=25000 esbuild@0.28.2 sass@1.108.2
.\node_modules\.bin\prettier.cmd --write renderer src/app/features/cv e2e/share.lab.ts
npm.cmd run lint
npm.cmd run build
Set-Location ..
# In a separate root terminal run the next command and leave it open.
node infra/scripts/local.mjs renderer
# Continue in the first root terminal with the preview already running.
@'
import {localSettings} from './infra/scripts/local.mjs';
import {readFileSync,writeFileSync} from 'node:fs';
const root=process.cwd().replaceAll('\\','/');
const server=readFileSync('infra/nginx.conf.template','utf8')
  .replaceAll('${BASE_DOMAIN}',localSettings().BASE_DOMAIN)
  .replaceAll('listen 8080','listen 127.0.0.1:8080')
  .replaceAll('http://renderer:4000','http://127.0.0.1:4000')
  .replaceAll('http://backend:8081','http://127.0.0.1:8081')
  .replaceAll('/usr/share/nginx/html',root+'/frontend/dist/madethis/browser');
writeFileSync('.local/nginx-test/nginx-1.30.2/conf/webmail.conf','pid logs/webmail.pid; events {} http { include mime.types;\n'+server+'\n}');
'@ | node --input-type=module
if ($LASTEXITCODE -ne 0) {throw 'Nginx preparation failed'}
$dir = "$root\.local\nginx-test\nginx-1.30.2"
Set-Location $dir
.\nginx.exe -t -c conf/webmail.conf
if ($LASTEXITCODE -ne 0) { throw 'Nginx configuration failed' }
if (((Test-Path logs/webmail.pid) -and (Get-Item logs/webmail.pid).Length -gt 0) -or (netstat -ano -p TCP | Select-String ':8080\s+\S+\s+LISTENING')) {throw 'Port or temporary gateway already in use'}
$gateway = Start-Process -FilePath "$dir\nginx.exe" -ArgumentList '-c','conf/webmail.conf' -WorkingDirectory $dir -WindowStyle Hidden -PassThru
try {
  Start-Sleep -Milliseconds 850
  if($gateway.HasExited) {throw "Temporary gateway did not start"}
  curl.exe -sS -H 'Host: unknown.test' -o NUL -w 'host %{http_code}\n' http://127.0.0.1:8080/
  curl.exe -sS -o NUL -w 'health %{http_code}\n' http://127.0.0.1:8080/actuator/health
  curl.exe -sS -o NUL -w 'private actions %{http_code}\n' http://127.0.0.1:8080/api/v1/me/connections/actions
  curl.exe -sS -o NUL -w 'non-issuer mcp %{http_code}\n' http://127.0.0.1:8080/mcp
  $env:SHARE_LAB = 'true'
  $env:TEST_HOSTED = 'true'
  $env:EDGE_BROWSER = 'true'
  Set-Location "$root\frontend"
  npm.cmd run e2e
  if ($LASTEXITCODE -ne 0) { throw 'Gateway browser tests failed' }
} finally {
  Remove-Item Env:SHARE_LAB, Env:TEST_HOSTED -ErrorAction SilentlyContinue
  Set-Location $dir
  if ((Test-Path logs/webmail.pid) -and ([int] (Get-Content logs/webmail.pid -First 1) -eq $gateway.Id)) {.\nginx.exe -c conf/webmail.conf -s quit}
}
Set-Location $root
# Repeat the closed release rehearsal from 8.5 before image export.
$env:REGCTL_CONFIG="$(Get-Location)\.local\regctl.json"
$env:DOCKER_CONFIG="$(Get-Location)\.local\empty-docker"
$env:PATH="$root\.local;C:\Program Files\Git\usr\bin;$env:PATH"
.\.local\regctl.exe image digest --platform linux/arm64 docker.io/library/node@sha256:57701ab7c5e907b8a28c043c4ae5dad66156fc2016bc05602f07d688cf2c0202
.\.local\regctl.exe image copy --platform linux/arm64 docker.io/library/node@sha256:d7c0d0e26a08caae4633b9be54935402065f0fa12746fbeabc4ce59a2e19c365 ocidir://.local/images/renderer:base
if ($LASTEXITCODE) {throw 'Missing renderer base'}
node infra/scripts/images.mjs --offline
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs README.md frontend infra
git diff --cached --stat
git diff --cached --check
git commit -m "feat: render approved CVs with isolated Angular server rendering and wildcard routing"
git status --short --branch
```

### Checkpoint 4.5

[Review connected client requests](PUBLISHING.md#45-review-connected-client-requests)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp "-Dtest=CvTest,McpTest,FoundationTest,SafetyTest" verify
Set-Location ..
# Restart Spring from section 3 in its own terminal before using the lab.
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv playwright.config.ts e2e/share.lab.ts e2e/mcp.lab.ts src/app/features/account/account.html
npm.cmd run lint
npm.cmd run build
$env:MCP_LAB="true"
try { npm.cmd run e2e } finally { Remove-Item Env:MCP_LAB }
Set-Location ..
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs README.md backend/src frontend/src frontend/e2e infra
git diff --cached --stat
git diff --cached --check
git commit -m "feat: require live client consent and owner review for publication requests"
git status --short --branch
```

### Checkpoint 4.6

[Report and recover public pages](PUBLISHING.md#46-report-and-recover-public-pages)

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
Set-Location ..
# Restart Spring from section 3 in its own terminal before using the lab.
Set-Location frontend
.\node_modules\.bin\prettier.cmd --write src/app/features/cv playwright.config.ts e2e/share.lab.ts src/app/features/account/safety.ts src/app/features/account/safety.html
npm.cmd run lint
npm.cmd run build
npm.cmd run format:check
npm.cmd run test:ci
Set-Location ..
# After restarting the renderer as in 4.4, run the gateway block in 4.4 in a fresh minute.
# This separate rendering check exercises the same sheet with synthetic data.
Set-Location frontend
@'
import {render} from './dist/renderer/render.mjs';
import {readFileSync} from 'node:fs';
import {chromium} from '@playwright/test';
import assert from 'node:assert/strict';
const page={photo:null,canonical:'http://sample.example.test:8080/',report:'http://example.test:8080/account/report?handle=sample',document:{
 personal:{fullName:'Kai Example',summary:'I build learning tools. My work helps teachers adapt print materials for readers on small screens.',links:[],location:'Dhaka, Bangladesh'},
 experience:[{employer:'North Studio',title:'Interaction designer',location:'',start:'2025-01',end:'',current:true,bullets:['Designed keyboard navigation for a digital library.']}],
 settings:{theme:'modern',order:['experience'],pageSize:'A4',indexable:false}}};
const html=await render(page,readFileSync('dist/renderer/page.html','utf8'));
const browser=await chromium.launch({channel:'msedge'});
try{
 const tab=await browser.newPage();
 for (const width of [320,390,768,1440]){
   await tab.setViewportSize({width,height:844});
   await tab.setContent(html);
   assert.equal(await tab.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true);
   const size=await tab.locator('app-cv-sheet').evaluate(el=>getComputedStyle(el).fontSize);
   console.log(width,size);
   assert.equal(size,'16px');
   if(width===390)await tab.screenshot({path:'../.local/website-mobile.png',fullPage:true});
 }
}finally{await browser.close()}
'@ | node --input-type=module -
Set-Location ..
$env:PATH="$root\.local\pg-client\pgsql\bin;C:\Program Files\Git\usr\bin;$env:PATH"
$env:PGDATABASE="madethis_test"
$env:PGHOST="127.0.0.1"
$env:PGUSER="madethis_local"
$env:PGPORT="55438"
$env:PGPASSWORD="local_demo_only"

@'
set -eu
for f in infra/scripts/*.sh; do bash -n "$f"; done
if bash infra/scripts/deploy.sh --unexpected; then exit 2; fi
if env -u PROJECT_CONFIG_FILE bash infra/scripts/deploy.sh --apply; then exit 2; fi
bash infra/scripts/rehearse-recovery.sh
# end
'@ | & 'C:\Program Files\Git\bin\bash.exe' -s
if ($LASTEXITCODE) {throw 'Recovery failed'}
$env:REGCTL_CONFIG="$(Get-Location)\.local\regctl.json"
$env:DOCKER_CONFIG="$(Get-Location)\.local\empty-docker"
$env:PATH="$root\.local;C:\Program Files\Git\usr\bin;$env:PATH"
node infra/scripts/images.mjs --offline
git status --short --branch
git diff --stat
git diff --check
git ls-files --others --exclude-standard
git add -- docs backend/src/test frontend/src frontend/e2e frontend/renderer infra/scripts
git diff --cached --stat
git diff --cached --check
git commit -m "feat: connect guest reporting and protect withdrawn CVs during recovery"
git status --short --branch
```

## 17. Local acceptance

[Results and screenshots](ACCEPTANCE.md) · [Owner checkpoints](ROADMAP.md#owner-setup-and-live-verification)

Use section 2 in every terminal. Use the disposable PostgreSQL test database from section 3. Keep the native Spring, Angular and renderer previews in separate terminals. Rebuild and restart as in sections 3–4 and checkpoint 4.4. Browser labs create synthetic accounts. Separate test batches by a fresh minute. The development mail catcher enforces the same ten-attempt peer limit as the application. A fresh native JVM clears the short cooldown and private capture inbox but preserves the shared PostgreSQL budget. Never use production credentials or reset database quotas for tests.

### Application and browser exercises

```powershell
Set-Location backend
.\mvnw.cmd -o -B -ntp verify
if ($LASTEXITCODE) {throw 'Backend verification failed'}
Set-Location ..
node --test infra/scripts/local.test.mjs infra/email-worker/worker.test.mjs
if ($LASTEXITCODE) {throw 'Node tests failed'}
# Use the verified standalone Compose from 8.5 when the Docker CLI is absent.
@'
import {localSettings} from './infra/scripts/local.mjs';
import {execFileSync} from 'node:child_process';
const env = {...process.env,...localSettings()};
env.DB_NAME=env.DB_URL.split('/').at(-1);
execFileSync('.local/docker-compose.exe',['-f','infra/compose.yml','config','--quiet'],{env,stdio:'inherit'});
console.log('Validated the local Compose file.');
'@ | node --input-type=module -
if ($LASTEXITCODE) {throw 'Local Compose configuration failed'}
Set-Location frontend
npm.cmd run format:check
npm.cmd run lint
npm.cmd run test:ci
npm.cmd run build
# After restarting the native preview in separate terminals
npm.cmd run e2e
Set-Location ..
```

Run the [4.4 gateway block](#checkpoint-44) for publication. Repeat once with `HANDLE_LAB` and `DNS_LAB` both set to `true` in place of `SHARE_LAB`, retaining `TEST_HOSTED`. In a fresh terminal repeat using only `TEST_GATEWAY` to run the three gateway cases. Use separate PowerShell processes to avoid carrying switches between batches. The 3.9 PDF inspection follows the CV exercise. Repeat the 4.6 recovery exercise and section 14 deployment rehearsal separately.

```powershell
# Select a single lab per invocation from MCP_LAB, CV_LAB, SAFETY_LAB or MAIL_LAB.
$lab = 'CV_LAB'
Set-Location frontend
Start-Sleep -Seconds (62 - (Get-Date).Second)
Set-Item -Path "Env:$lab" -Value 'true'
try { npm.cmd run e2e } finally { Remove-Item -LiteralPath "Env:$lab" }
Set-Location ..
```

### Accessibility sample

This native browser sample intercepts only public configuration on loopback. It checks text tokens against the active canvas in each mode. The entire site still needs human review.

```powershell
Set-Location frontend
@'
import assert from 'node:assert/strict';
import {chromium} from '@playwright/test';
const browser = await chromium.launch({channel:'msedge'});
const luminance = hex => {
  const digits = hex.slice(1);
  const bytes = (digits.length===3 ? [...digits].map(x=>x+x).join('') : digits).match(/../g);
  return bytes.reduce((value,byte,i)=>{
    const c=parseInt(byte,16)/255;
    return value+[0.2126,0.7152,0.0722][i]*(c<=0.04045 ? c/12.92 : ((c+0.055)/1.055)**2.4);
  },0);
};
try {
  const page=await browser.newPage({viewport:{width:375,height:820}});
  for(const colorMode of ['light','dark','system']){
    for(const colorScheme of ['light','dark']){
      await page.route('**/api/v1/config',async r=>{
        const response=await r.fetch();
        await r.fulfill({json:{...await response.json(),colorMode,glassMode:'solid'}});
      });
      await page.emulateMedia({colorScheme,reducedMotion:'reduce'});
      await page.goto('http://127.0.0.1:4200/');
      await page.getByRole('button',{name:'How it works'}).waitFor();
      const [scheme,blur,canvas,...text]=await page.locator('.site').evaluate(el=>{
        const s=getComputedStyle(el);
        return [s.colorScheme,...['--glass-blur','--canvas','--ink','--muted'].map(key=>s.getPropertyValue(key).trim())];
      });
      assert.equal(scheme,colorMode==='system'?colorScheme:colorMode);
      assert.equal(blur,'none');
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
      for(const c of text){
        const pair=[luminance(canvas),luminance(c)].sort((a,b)=>a-b);
        const ratio=(pair[1]+.05)/(pair[0]+.05);
        console.log(colorMode,colorScheme,c,ratio.toFixed(2));
        assert.ok(ratio>=4.5);
      }
      await page.unrouteAll();
    }
  }
} finally {await browser.close()}
'@ | node --input-type=module -
if ($LASTEXITCODE) {throw 'Color checks failed'}
Set-Location ..
```

### Dependencies and repository hygiene

Review any missing metadata in the corresponding JAR or original dependency before redistributing. The npm advisory query sends public dependency metadata to the registry. The Git inspection lists paths only. A grep exit status of one means no pattern matched.

```powershell
Set-Location frontend
npm.cmd ls --depth=0
npm.cmd audit --omit=dev --audit-level=high --fetch-retries=1 --fetch-timeout=15000
node -e "const p=Object.values(require('./package-lock.json').packages).filter(x=>!x.dev);console.log([...new Set(p.map(x=>x.license))]);"
Set-Location ..
git ls-files -- '*.env' '.env*' '*.key' '*.pem' '*.dump' '*.p12'
git grep -Il -E '(BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY|gh[pousr]_[[:alnum:]]{30,}|AKIA[A-Z0-9]{16})' -- .
@'
from pathlib import Path
from zipfile import ZipFile
import xml.etree.ElementTree as ET
from collections import Counter

repo = Path('.local/m2')
def licenses(p,depth=0):
    if not p.is_file() or depth>10: return ['Review metadata']
    x=ET.parse(p)
    found = [l.text.strip() for l in x.findall('{*}licenses/{*}license/{*}name') if l.text]
    if found:return found
    parent=x.find('{*}parent')
    if parent is None:return ['Review metadata']
    group,artifact,version=[parent.findtext('{*}'+k) for k in ['groupId','artifactId','version']]
    return licenses(repo/group.replace('.','/')/artifact/version/(artifact+'-'+version+'.pom'),depth+1)

with ZipFile('backend/target/platform-0.1.0.jar') as boot:
    jars={Path(f).name for f in boot.namelist() if f.startswith('BOOT-INF/lib/') and f.endswith('.jar')}
mapping={x.name:x for x in repo.rglob('*.jar') if x.name in jars}
stats=Counter()
for key in sorted(jars):
    labels=licenses(mapping[key].with_suffix('.pom')) if key in mapping else ['Review metadata']
    if 'Review metadata' in labels: print(key)
    stats.update(labels)
print(len(jars),'JARs',stats)
'@ | py.exe -
@'
from zipfile import ZipFile
from io import BytesIO
with ZipFile("backend/target/platform-0.1.0.jar") as jar:
    path=next(x for x in jar.namelist() if "jarmode-tools" in x)
    with ZipFile(BytesIO(jar.read(path))) as nested:
        for x in nested.namelist():
            if 'LICENSE' in x: print(x,nested.read(x)[:135])
'@ | py.exe -
```

### Publication history

These commands record authorized Git operations. Review changed paths and stop on any unexpected history. Never repeat a push without authorization. The [first run](https://github.com/IttehadT/madethis/actions/runs/51942647025) checked the 17 commits through `b382700`. The follow-up verifies a simultaneous three-writer save and includes the acceptance evidence. There is no deployment step.

```powershell
git status --short --branch
git diff --check
git log --oneline origin/main..HEAD
git ls-remote --heads origin refs/heads/main
# Database restart check committed separately before the first push
git add -- .github/workflows/ci.yml
git diff --cached --check
git commit -m "ci: verify private readiness and migration history across a Compose database restart"
# For the acceptance follow-up, use only the reviewed test, screenshots and documentation
git add -- backend/src/test/java/org/madethis/platform/mcp/McpTest.java README.md SECURITY.md CONTRIBUTING.md docs
git diff --cached --stat
git diff --cached --check
git commit -m "test: verify competing CV edits and document phase acceptance and hosting readiness"
```

The following verification and push were performed separately for each checkpoint. Follow the exact returned URL until the run completes, including cleanup. Only then fast-forward the local main branch.

```powershell
$ErrorActionPreference='Stop'
$release = git rev-parse HEAD
if ((git branch --show-current) -ne 'feature/cv-publishing' -or (git status --porcelain)) {throw 'Check the release branch'}
git merge-base --is-ancestor origin/main $release
if ($LASTEXITCODE) {throw 'Unexpected divergence'}
git diff --check origin/main..HEAD
if ($LASTEXITCODE) {throw 'Diff needs attention'}
git rev-list --count origin/main..HEAD
git push origin feature/cv-publishing:refs/heads/main
if ($LASTEXITCODE) {exit $LASTEXITCODE}
$remote = git ls-remote --heads origin main
if (($remote -split '\s+')[0] -ne $release) {throw 'Unexpected remote tip'}
$remote
$release = git rev-parse HEAD
$uri = "https://api.github.com/repos/IttehadT/madethis/actions/runs?head_sha=$release"
$runs = curl.exe -fsSL --max-time 20 $uri | ConvertFrom-Json
if ($LASTEXITCODE) {exit $LASTEXITCODE}
$runs.workflow_runs | Select-Object html_url,head_sha,status,conclusion | Format-List
git switch main
git merge --ff-only --quiet feature/cv-publishing
git status --short --branch
```
