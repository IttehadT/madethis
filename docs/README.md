# madethis documentation

**Next up** — [0.2 · Establish local version control](ROADMAP.md#phase-0-foundation).

## Where to look

| Question | Source |
| --- | --- |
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

Update the **Next up** line when work changes hands. Record a short row per meaningful result. Include the item ID, date, changed area, command or test reference, observed outcome, skipped checks and next dependency. Record owner reviews here before advancing to another phase. Keep test data synthetic and omit machine paths, secrets, private content and account identifiers.

| Date | Item | Result and evidence | Remaining work |
| --- | --- | --- | --- |
| 2026-12-25 | Planning | Split the nine phases into [testable tasks](ROADMAP.md). Added the local templates and teaching workflow. | Owner review and environment check in 0.1. |
| 2026-12-25 | Local files | Created the [local settings and credential files](OPERATIONS.md#22-public-metadata-and-secret-configuration). An isolated `git check-ignore -v -n` confirmed Git ignores both and allows their templates and the public settings. | No application, Compose or live provider tests have run. |
| 2026-12-25 | Scope review | Moved CV editing and publishing to the end of feature development. Scheduled the related MCP, DNS and privacy tests alongside their dependencies. | Confirm the full installation in 8.6–8.13. |
| 2026-12-25 | Branding | Removed the redundant public settings copy. Added logo and appearance defaults and translated the five design references into the specification. | Implement and verify the resolved test domain and visual modes in 0.5–0.8. |
| 2026-12-25 | Planning checks | Node verified 104 local links, all 73 task IDs in the revised order, C01–C20 references and distinct configuration keys. Repeating the PowerShell setup preserved local file contents and timestamps. | These checks cover documents and settings. Runtime and visual tests start in Phase 0. |
| 2026-12-25 | 0.1 | Verified Git 2.47.0, Java and javac 21.0.13.1, Maven 3.9.15, Node 24.24.0 and npm 11.21.3. The isolated toolchain leaves the machine defaults unchanged. Selected Boot 4.2.1 and Spring AI 2.1.1 per the linked stack requirements, Angular CLI 22.3.2 and TypeScript 6.0.x. | No Docker engine or WSL distribution available. |

## Open issues and decisions

| Related item | What remains unresolved | How we will resolve it |
| --- | --- | --- |
| 0.2 | The supplied project folder has no Git history. | Review the initial file list, then initialize locally and teach the first commit. |
| 0.4 | Docker was unavailable on the current PATH. | Verify a compatible container runtime and Compose for database tests. Earlier steps can proceed. |
| 0.6 | The owner will supply the logo. | Use the configured brand name while waiting. Prefer a transparent SVG or a large transparent PNG. |
| 8.7–8.12 | External integrations and free allowances are unverified. | Use fakes for local development. Review existing resources with the owner as each integration approaches and record controlled live checks separately. |

When an issue is resolved, move its outcome into the work record and remove its open entry. Keep product decisions in [PROJECT.md](PROJECT.md), setup changes in [OPERATIONS.md](OPERATIONS.md) and task status in [ROADMAP.md](ROADMAP.md). Update the relevant sections in place so future sessions can resume without a separate document for each conversation.
