# madethis

Claim a name, publish a CV at your personal subdomain or point it to a website you already host. Your name can also give you a private web inbox with forwarding, compose and reply. You can edit your CV, export a PDF and use a connected AI assistant to manage your profile.

**Project status** — Planning and local configuration are in place. Application development starts in Phase 0. No public service has been deployed.

The goal is a free, open-source service. Hosted pages share one wildcard DNS record. External DNS records and email addresses have separate limits, so check their availability before offering either feature. The operator pays for the domain and keeps the deployment within free provider allowances.

## Start here

| File | Purpose |
| --- | --- |
| [Documentation and progress](docs/README.md) | Current handoff, work record, open issues and feature map. |
| [Implementation roadmap](docs/ROADMAP.md) | Checkable learning units and demonstrations across nine phases. |
| [Public project configuration](config/project.env) | Domain, brand name, logo, appearance modes, attribution and repository metadata. |
| [AGENTS.md](AGENTS.md) | Mandatory repository guidance for Codex, other coding agents and human contributors. |
| [Project specification](docs/PROJECT.md) | Product scope, architecture, data contracts, user interface, security, implementation milestones and acceptance criteria. |
| [Operations guide](docs/OPERATIONS.md) | Local development, zero-cost hosting, DNS, deployment, domain migration, recovery and release checks. |

### Local preparation

Start at the [current checkpoint](docs/README.md). Review the [Phase 0 plan](docs/ROADMAP.md#phase-0-foundation) and verify the local tools before writing application code.

Edit [config/project.env](config/project.env) once for the site's identity and appearance. The [PowerShell setup](docs/OPERATIONS.md#22-public-metadata-and-secret-configuration) prepares two Git-ignored files. `.env.local` contains local runtime options and `.env.secrets` holds the local test database password. During Phase 0, local startup will derive a safe `.test` address from the shared domain. The application startup and test commands are still planned.

## Technology

Java 21, Spring Boot 4, Spring MVC, Spring Security, Spring Data JPA/Hibernate, Flyway, Spring AI MCP, Angular, TypeScript, Reactive Forms, SCSS/CSS custom properties, PostgreSQL, Maven, Docker Compose, Nginx and GitHub Actions.

Use a modular monolith. Ship a single repository and a single operational deployment. Use free and open-source dependencies and a self-hosted database. See the specification for compatibility and version pinning.

## Development workflow

1. Create a feature branch from the default branch.
2. Read the relevant scope and acceptance tests.
3. Implement a working vertical slice with its tests, educational comments and documentation.
4. Run the local build, formatting, lint, unit and integration tests.
5. Open a small, reviewable pull request describing the user impact, design decisions, test evidence and migration or configuration changes.

Local development must be reproducible without a paid account, live credentials or an AI subscription. A public-service operator remains responsible for configuring a domain, external identity provider credentials and any infrastructure credentials.

## Contributing

- Contributions are welcome after the source repository is published. Be considerate and keep discussions focused on the project.
- Open an issue for substantial changes. Small documentation, accessibility, translation, test and bug-fix contributions are welcome.
- Keep new feature work within the documented scope. Update the relevant document when an agreed decision changes.
- Do not commit secrets, real user data, access tokens, provider credentials, private CVs, email contents, local database files, generated build directories or licensed assets that cannot be redistributed.
- Use synthetic fixtures in all demos and tests. Follow the repository's license and dependencies' redistribution terms.
- Open-source code, service-operation rules and users' content rights are separate. Publishing a portfolio must never grant the project a license to republish the user's CV for unrelated purposes.

Security vulnerabilities must be reported privately through the repository's Security Advisory reporting feature or a maintainer-provided security contact once configured. Do not publicly post live secrets, exploits against production users or private user records. Operators can use an in-app abuse report for public content.

The code and documentation use the [MIT License](LICENSE). Keep its original copyright and permission notices when copying or modifying the project. See [project metadata](config/project.env) for current attribution and deployment branding. Before public release, confirm the public repository address and enable private vulnerability reporting. User CV and private email content are outside the project source-code license. This handoff does not publish a repository or deploy a service.
