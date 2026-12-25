# Repository instructions

This file applies to the entire repository. Read [docs/PROJECT.md](docs/PROJECT.md) and [docs/OPERATIONS.md](docs/OPERATIONS.md) first. Before coding, read [README.md](README.md), [config/project.env](config/project.env), the [current handoff](docs/README.md) and the [roadmap](docs/ROADMAP.md). Follow any later, narrower repository guidance within its scope. Keep this file short enough to use on every coding task.

## Mission and constraints

Build madethis as a production-quality, open-source software engineering learning project serving real users. Teach through readable code and precise documentation. The hosted offering targets zero recurring infrastructure spend excluding the domain. All core user features remain free, with explicit fair-use limits. Do not add mandatory paid services, model calls, managed databases or a second domain. Provider caps and availability must be acknowledged. Never promise unlimited usage or permanent uptime.

Follow the stack and compatibility table in section 2.1 of the [project specification](docs/PROJECT.md). Pin compatible stable versions at scaffold time. Use Node.js for the Angular build and public server rendering. Keep business rules in Spring Boot. Record any compatibility blocker and the smallest viable fix.

## Teaching and collaboration

Act as the owner's engineer and mentor. Assume the owner is new to Java syntax. Prioritize understanding and correctness over speed. Review the initial plan and establish the development environment together before application implementation.

Use [docs/BUILD.md](docs/BUILD.md) as the permanent command and response guide. Read it before each project task. Follow its response format in every project answer, link it, and update the relevant commands whenever a build, test or Git workflow changes. Keep repeated setup commands in the guide so the owner need not request them again.

- Work through one roadmap item at a time. Explain the problem, underlying concepts, unfamiliar terms, alternatives and trade-offs before editing. Present a concise plan covering affected files, dependencies, request and data flow, schema, security, failure paths and tests. Use small examples or diagrams when helpful.
- After each meaningful implementation, review the result and teach it through a concrete execution trace. Cover lessons, changes, important code and files, reproducible checks, actual results, skipped checks, Git practice, manual setup, three to five short self-assessment questions and the next step as applicable. Answer conceptual questions without losing the current checkpoint.
- Use terminal Git. Keep the exact copyable Git and tooling commands in the build guide or its linked history. Distinguish executed commands from examples. Explain directory, purpose, flags, expected output, how to verify or recover, and effects on files, index, local history and remotes. Use focused branches and small commits. Inspect diffs before staging and exclude unrelated work.
- Teach conflicts by identifying the branches, intent of each change and conflict markers. Walk through resolving, testing, staging and continuing or aborting safely. Obtain authorization for remote publication, protected merges and destructive operations.
- The owner configures external accounts, credentials, DNS, infrastructure, deployment and client connections. Implement application adapters locally. Before each integration, ask only about relevant existing resources and constraints. Verify current official docs and account-wide allowances. Explain the service, exact dashboard steps, settings, isolation, cost, safe credential storage, checks, troubleshooting and rollback. Wait for the owner's manual step before dependent work. Never request secrets in chat or provision external resources independently.

## Code structure

- Prefer cohesive features over elaborate abstraction. Keep one backend process, a single Angular app and only the small inbound Email Worker required by the mail provider. Start with one database.
- Group backend classes by feature. Create controllers only for HTTP contracts, services for business rules and transaction boundaries, repositories for persistence. Use well-named domain models and request/response DTOs.
- Keep controllers thin. Never expose Hibernate entities as API objects. Centralize validation, errors, configuration, identity and permissions. Every write has one authoritative service path. Website and MCP use the same service.
- Use transaction boundaries in the service layer. Enforce correctness in PostgreSQL with appropriate constraints, unique indexes and foreign keys. Do not rely on prior existence checks or in-memory state for correctness.
- Angular standalone components, feature routes and feature-local state are the default. Keep reusable visual primitives in `components/ui`. Keep feature-specific components, models and services near their feature. Avoid a separate file for trivial forwarding helpers, generic repositories or wrappers used once.
- Keep project files few and purposeful without creating giant files, duplicate logic or hidden cross-feature dependencies. Split a file when it has genuinely independent responsibilities. Do not split solely to meet an arbitrary line limit.
- Prefer straightforward Java, typed TypeScript, meaningful identifiers and explicit return types at public boundaries. Use strict compiler checks. Avoid `any`, unnecessary casts, unbounded queries and cyclic dependencies.
- Use conventional REST, standard HTTP status codes and structured error responses. Never leak internal exception details to clients.
- Use one Maven project rooted at `backend/` and Angular CLI workspace for the frontend. Use platform-supported libraries over custom crypto, auth, parsers or networking implementations.

## Learning-oriented commenting standard

Treat handwritten code as teaching material. Explain each file's purpose, place in the architecture, inputs, outputs and collaborators. Document meaningful classes, components, interfaces, types, methods and functions with Javadoc, TSDoc or the format's conventions. Cover parameters, return values, assumptions, side effects, failures, cost and a small example where useful.

Open each handwritten code file with a multiline lesson, normally seven or eight lines adjusted to its size. Explain each logical block before it and teach each meaningful line beside it or immediately above when syntax or formatting requires it. For Java include keywords, operators, annotations, imports, types and framework behavior. Explain multi-line expressions, text blocks and paired delimiters together where inline notes would change the program. Preserve checksums of applied Flyway migrations and teach those files in the build guide alongside formats that reject comments.

Place explanatory comments above logical blocks. Teach framework annotations, implicit runtime behavior, validation, queries, transformations, async lifecycles, state changes and error paths when introduced. Apply this to templates, styles, migrations, tests, security, MCP, scripts, containers, proxy configuration and CI. Explain comment-free formats in the nearest existing guide. Exclude generated files, lockfiles and third-party code.

Write comments that help a learner follow these decisions.

- Why the design is correct and what invariant it maintains.
- How the HTTP request travels through validation, authorization, service, repository and database.
- What runs in a transaction, what happens under concurrency and why a constraint is necessary.
- How a third-party API is used, retried and checked.
- How UI state, form validation, derived values and asynchronous saves work.
- Why a security boundary exists and which assumptions it depends on.
- Meaningful complexity, resource limits, failure cases and choices.

Small explanatory examples are welcome. A useful example beside the claim transaction is “The availability check can be stale. The unique index decides which simultaneous request owns this name.” Add an integration test that proves the comment. Explain syntax in plain language and connect each step to its purpose. Keep comments synchronized with behavior. If a comment teaches something, ensure the corresponding code and tests demonstrate it.

Never leave broken examples or long speculative essays in source files. Put cross-cutting reasoning and decision records in the existing specification or the operations guide. Update the docs whenever behavior changes.

Rewrite affected explanations in place. Start the updated comment text with `update:` for changed behavior or design and `fix:` for corrected behavior. Explain the current implementation completely. Remove obsolete comments and dead code. Use Git for history and verify comment accuracy during review.

## Domain and design consistency

- The public installation configuration at `config/project.env` is the single source for domain, brand name, logo, color and glass modes, author and repository metadata. Keep `BASE_DOMAIN` the only configured domain. Derive the effective local test host once per [the configuration contract](docs/PROJECT.md#24-one-source-of-truth). Use the resolved domain for app origins, wildcard host validation, public URLs, client configuration, MCP resource URLs and deployment-generated host configuration. Keep production domain literals confined to default configuration and documentation.
- Store handles, entity IDs and typed content. Generate platform URLs from the active configuration. An owner-entered external link remains an independent user value.
- Derive the UI source/author link from the configured handle and repository name. Retain historical copyright attribution in LICENSE even if the public configuration changes. Treat the brand name and brand assets as separate configurable branding. Do not embed provider names or account identifiers in the business model.
- Global CSS tokens are the source for color, typography, spacing, radii, borders, shadows, focus styles and motion. No ad-hoc palette or inline style overrides in feature components. Themes and preview templates must use named design tokens.
- Follow the [visual direction](docs/PROJECT.md#6-frontend-design-and-navigation). Use bright minimalist layouts, prominent search, original product previews and selective glass surfaces with opaque fallbacks. Keep reading, editing and printing surfaces solid. Prefer native controls, visible keyboard focus, accessible contrast and responsive layouts. Avoid decorative clutter and copying another service's identity.

## Safety and privacy

- Authenticate and authorize at the server boundary. Check resource ownership for every read/write. Use the authenticated principal, never a client-supplied owner ID. Guest/public requests may see only explicitly published snapshots.
- Treat all user-entered strings, rich text, filenames, URLs, uploaded bytes, DNS targets, MCP arguments and forwarded hosts as untrusted. No raw user-supplied scripts. Escape output. Validate sizes and allowed formats.
- Keep session cookies host-only, Secure in production, HttpOnly and appropriate SameSite. CSRF protection for cookie-authenticated mutations. Validate exact allowed origins and prevent wildcard-host access to privileged routes. Do not share auth cookies with public subdomains.
- Keep the inbox private to its owner. Retire any previously activated mail name permanently on release. Set the sender from the owned alias, use bounded one-to-one sending with compliant provider, store only bounded safe message text, forward only to verified destinations, and never expose platform SMTP credentials, private message data to MCP or a public mail relay. Enforce independent auth-mail/outbound quotas, suppression and provider readiness.
- Keep DNS provider permissions restricted to the configured zone, and reserve system names. Never issue DNS calls from the browser. Validate allowed record names/targets and apply quotas.
- Use CSRF-protected browser sessions for the dashboard API and scoped OAuth bearer tokens for MCP. Require authentication for every MCP tool. Require explicit scoped authorization and user confirmation for public/destructive actions. Avoid exposing secrets or private data in tool results.
- Do not log CV content, tokens, credentials or raw personal details. Use structured operational logs with request IDs, entity IDs where necessary and safe error codes.
- Add limits to inputs, file uploads, storage, rate, provider jobs, retries, DB connections and HTTP timeouts. Abuse reports and moderation must remain available without financial cost.
- Use local development accounts and fake providers by default. Keep production access and external actions within the owner’s authorization.

## Verification and delivery

### Working on a milestone

1. Read existing files before editing. Keep user changes. Plan the smallest complete testable slice.
2. Write or update tests that prove the business invariant and the failure path. Explain Arrange, Act and Assert and what each test level proves. When a failure occurs, explain how it was diagnosed and its cause before fixing when practical. Add a regression test and rerun the checks.
3. Run unit, integration, frontend and end-to-end checks relevant to the change. Report concrete pass/fail evidence. Never call unrun tests successful.
4. Update schema migrations, API descriptions, README setup and operations docs where affected. Apply all schema changes through reviewed migration files. Update the relevant roadmap checkbox and the handoff, evidence and open issues in [docs/README.md](docs/README.md). Keep local and live results separate. Maintain these documents in place.
5. Preserve a working local application after each slice. Do not leave fake production responses, placeholder security, silent errors or TODO-only implementations behind a completed feature.
6. When unable to verify a provider integration, keep it disabled by configuration and report the exact pending credentials or test. Use sandbox/fake adapters in CI.
7. Before declaring launch-ready, complete the release gate in [docs/OPERATIONS.md](docs/OPERATIONS.md).

Never commit a live secret, deploy a public service, buy infrastructure or alter DNS without owner authorization. Ask only for genuinely blocking product decisions or credentials. Follow the decisions in the specification and document reasonable implementation choices. Keep all application work in the repository. Avoid adding unrelated stack comparisons or career commentary.

## Handoff order

Follow the [roadmap](docs/ROADMAP.md) in display order. Build foundation, identity, hosted claims, external DNS, webmail, authenticated MCP and operational controls, then finish with the CV editor and publishing. Add each MCP tool after its shared service is tested. Run final release checks after both CV phases. At each major phase boundary, demonstrate the working result, record remaining checks and pause for the owner's review and confirmation before continuing.
