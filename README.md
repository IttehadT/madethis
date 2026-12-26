# madethis

**Local build complete through 8.6.** See the [tested features and screenshots](docs/ACCEPTANCE.md), [setup commands](docs/BUILD.md), [contribution guide](CONTRIBUTING.md) and [security reporting process](SECURITY.md). Public registration and provider connections remain closed. The [hosting plan](docs/OPERATIONS.md#hosting-decision-for-this-installation) keeps the existing registrar and targets one ARM64 host.

[Search for a website name](http://127.0.0.1:4200/) against the local PostgreSQL registry. Verified accounts can claim one available name automatically and manage it in [account settings](http://127.0.0.1:4200/account/settings). Use **Public preview and privacy** in the CV editor to select exactly what to share on a claimed hosted name. Review the saved copy and explicitly approve it. Publishing, replacement and withdrawal use the [local wildcard setup](docs/BUILD.md#native-wildcard-check).

**Create a private CV.** Sign in and [open the editor](http://127.0.0.1:4200/account/cv) with or without a website name. Add sections and an optional photo. Try the four themes, choose A4 or Letter, then select **Print / PDF** and **Save as PDF** in the browser. On a phone, open **Preview** to see the print controls. The file includes the personal details visible in this private preview. Check it before sharing. The [nine lessons](docs/CV.md) and [build guide](docs/BUILD.md#15-cv-editor) cover verification, autosave, merging and recovery.

**Try the operations lab.** [Report a handle](http://127.0.0.1:4200/account/report) or use a disposable account to try export and deletion in [account settings](http://127.0.0.1:4200/account/settings). The [five lessons](docs/OPERATIONS-LAB.md) cover moderation, privacy, capacity, encrypted recovery and a failed upgrade. The [build guide](docs/BUILD.md#14-operations-lab) keeps the rehearsal local. Live providers and public registration remain closed on the staging profile.

**Try a connected client locally.** The [MCP lab](docs/MCP.md) uses the [official Inspector](https://github.com/modelcontextprotocol/inspector) over authenticated Streamable HTTP. Check an available name, list CV themes, read or edit a private draft with explicit permission, reserve an unpublished name or suggest a DNS change, publication or withdrawal for browser approval. See [the commands](docs/BUILD.md#13-phase-7-mcp-lab) for setup, testing and disconnect. There is no live connector or required model API.

**Try private webmail locally.** Claim a name and complete the security check in [account settings](http://127.0.0.1:4200/account/settings). Open the mailbox, verify a synthetic address, simulate verification, activate and receive a sample. Reply to the selected address and refresh Sent. The local relay only simulates acceptance. An activated email name retires permanently on release. Read the [webmail lab](docs/WEBMAIL.md), [commands](docs/BUILD.md#12-phase-6-webmail-lab) and [live provider gates](docs/OPERATIONS.md#webmail-operator-checks).

**External DNS works in local simulation.** [Website settings](http://127.0.0.1:4200/account/settings) let the owner review and confirm a destination, watch provider progress and return to unpublished hosting. See the [DNS lab](docs/DNS.md) for scope and recovery. Live DNS changes are disabled.

**Phase 2 works locally.** See the [six handle lessons](docs/HANDLES.md) and [local wildcard exercise](docs/BUILD.md#native-wildcard-check). [Register](http://127.0.0.1:4200/account/signup) with the private development inbox or [sign in](http://127.0.0.1:4200/account/login) through a simulated provider. Passwords, verification, recovery, linked methods and session controls use Spring and PostgreSQL. See the [learning lab](docs/IDENTITY.md) and [progress tracker](docs/README.md). Production providers and public deployment remain disabled.

The goal is a free, open-source service. Hosted pages share one wildcard DNS record. External DNS records and email addresses have separate limits, so check their availability before offering either feature. The operator pays for the domain and keeps the deployment within free provider allowances.

## Start here

| File | Purpose |
| --- | --- |
| [Build and learning guide](docs/BUILD.md) | Start the prepared checkout, check PostgreSQL, test changes and follow the Java source. |
| [Documentation and progress](docs/README.md) | Current handoff, work record, open issues and feature map. |
| [Implementation roadmap](docs/ROADMAP.md) | Checkable learning units and demonstrations across nine phases. |
| [Public project configuration](config/project.env) | Domain, brand name, logo, appearance modes, attribution and repository metadata. |
| [AGENTS.md](AGENTS.md) | Mandatory repository guidance for Codex, other coding agents and human contributors. |
| [Project specification](docs/PROJECT.md) | Product scope, architecture, data contracts, user interface, security, implementation milestones and acceptance criteria. |
| [Operations guide](docs/OPERATIONS.md) | Local development, zero-cost hosting, DNS, deployment, domain migration, recovery and release checks. |

### Local preparation

Use the [PowerShell setup](docs/OPERATIONS.md#22-public-metadata-and-secret-configuration) to create `.env.local` and `.env.secrets` from the examples. Keep the testing password local. Edit [config/project.env](config/project.env) to change the public identity. Leaving `BRAND_LOGO` blank displays the configured brand as text. The launcher derives a `.test` domain and rejects conflicting settings.

For the [verified native setup](docs/OPERATIONS.md#24-native-development-and-tests), run Spring and Angular on loopback and open [the preview](http://127.0.0.1:4200/). With a Docker engine, start the [Compose stack](docs/OPERATIONS.md#23-local-compose) with `node infra/scripts/local.mjs up`. [GitHub Actions verified](docs/BUILD.md#checking-the-github-run) Testcontainers, the full local stack and [database recovery through Phase 4](https://github.com/IttehadT/madethis/actions/runs/51942647025).

## Technology

Versions selected and tested on 2026-12-25. See the [stack and compatibility references](docs/PROJECT.md#21-stack) and [verification record](docs/README.md#work-record).

| Area | Versions |
| --- | --- |
| Backend | Temurin 21.0.13.1, Maven 3.9.15 with Wrapper 3.3.4, Spring Boot 4.2.1, Spring AI 2.1.1, Spring Security 7.2.1 for the MCP lab |
| Frontend | Node 24.24.0, npm 11.21.3, Angular 22.3.4, CLI 22.3.2, TypeScript 6.0.3, Vitest 5.1.2 and Playwright 1.66.1 |
| Services | PostgreSQL 18.7, Flyway managed by Boot, Nginx 1.30.2 and Compose 2.40.3 for configuration validation |

Spring MVC, Security and Actuator serve the preview. Flyway manages the schema. JDBC runs the conditional token update in the account transaction. JPA joins with domain entities. The Angular page uses a typed reactive form. The native launcher enables the local MCP server on the Angular preview origin. External access remains off by default.

## Development workflow

1. Create a feature branch from the default branch.
2. Read the relevant scope and acceptance tests.
3. Implement a working vertical slice with its tests, educational comments and documentation.
4. Run the local build, formatting, lint, unit and integration tests.
5. Open a small, reviewable pull request describing the user impact, design decisions, test evidence and migration or configuration changes.

Local development must be reproducible without a paid account, live credentials or an AI subscription. A public-service operator remains responsible for configuring a domain, external identity provider credentials and any infrastructure credentials.

## Contributing

- Contributions are welcome. Be considerate and keep discussions focused on the project.
- Open an issue for substantial changes. Small documentation, accessibility, translation, test and bug-fix contributions are welcome.
- Keep new feature work within the documented scope. Update the relevant document when an agreed decision changes.
- Do not commit secrets, real user data, access tokens, provider credentials, private CVs, email contents, local database files, generated build directories or licensed assets that cannot be redistributed.
- Use synthetic fixtures in all demos and tests. Follow the repository's license and dependencies' redistribution terms.
- Open-source code, service-operation rules and users' content rights are separate. Publishing a portfolio must never grant the project a license to republish the user's CV for unrelated purposes.

Security vulnerabilities must be reported privately through the repository's Security Advisory reporting feature or a maintainer-provided security contact once configured. Do not publicly post live secrets, exploits against production users or private user records. Operators can use an in-app abuse report for public content.

The code and documentation use the [MIT License](LICENSE). Keep its original copyright and permission notices when copying or modifying the project. See [project metadata](config/project.env) for current attribution and deployment branding. Before public release, confirm the public repository address and enable private vulnerability reporting. User CV and private email content are outside the project source-code license. The source is public. Application hosting is still local.
