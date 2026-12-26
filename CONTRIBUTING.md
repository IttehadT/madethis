# Contributing to madethis

Start with [the build guide](docs/BUILD.md) and [project constraints](AGENTS.md). Choose a small change from the [roadmap](docs/ROADMAP.md). Explain the user-visible behavior and how you expect it to fail safely.

1. Create a topic branch. Keep your private settings and credentials out of Git. Use synthetic accounts and the local provider simulators.
2. Add a test for the behavior, including a denial or failure path. For changes to shared data, consider two simultaneous requests and a stale revision.
3. Use a new migration for schema changes. Keep controller, service and database checks aligned. Reuse the same service for web and connected clients.
4. Update the relevant lesson, API description and reproducible commands. Explain the invariant beside the code.
5. Run the [backend](docs/BUILD.md#3-database-and-backend) and [frontend](docs/BUILD.md#4-angular-and-browser-checks) checks and the affected browser lab. Record the actual results and any untested cases.
6. Open a pull request with the problem, change, verification and rollback steps. Use fictional data in screenshots. Leave deployment, provider changes and DNS to the operator.

For a security issue, use the [private disclosure instructions](SECURITY.md).
