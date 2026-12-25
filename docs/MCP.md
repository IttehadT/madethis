# MCP lab

Use the [build guide](BUILD.md#13-phase-7-mcp-lab). Local data is synthetic. External client connections are unverified. Read the [tests](../backend/src/test/java/org/madethis/platform/mcp/McpTest.java) alongside each example.

## 7.1 Authenticate every request

[McpSite](../backend/src/main/java/org/madethis/platform/mcp/McpSite.java) derives the issuer from the installation. Local development uses the permitted loopback exception at http://127.0.0.1:4200. [McpSecurity](../backend/src/main/java/org/madethis/platform/mcp/McpSecurity.java) exposes a public discovery document and a separate protected POST. A missing bearer token produces 401 with a metadata URL. The client can learn where to ask for permission without seeing private tools. Spring's generic metadata filter initially omitted the issuer, so the metadata endpoint now has its own chain. [Spring AI](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-server-boot-starter-docs.html) handles stateless Streamable HTTP. [Spring Security](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html) checks token signatures.

**Review.** Who issued the token? The configured issuer. Which service may use it? The single audience ending in /mcp. What if the grant was deleted? A valid signature still fails the database check.

**Checked** — Seven focused tests passed, including a real MCP initialize request, wildcard denial, discovery, expiry, wrong issuer, wrong audience and revocation.

## 7.2 Approve a client

[OAuthBoundary](../backend/src/main/java/org/madethis/platform/mcp/OAuthBoundary.java) accepts one pre-registered confidential client. Start signed in on the issuer origin. The client chooses a fresh verifier and supplies its S256 challenge, exact redirect and resource. After explicit consent the client redeems a two-minute code with its verifier and client authentication. The [authorization store](../backend/src/main/java/org/madethis/platform/mcp/McpAuthorizations.java) changes a browser-bound five-minute request into a separate seven-day grant. Refresh rotates the credential. Disconnect cascades through [V17](../backend/src/main/resources/db/migration/V17__mcp_authorizations.sql). Treat the standard Spring JDBC token table as secrets on encrypted storage. Follow the [MCP authorization specification](https://modelcontextprotocol.io/specification/2025-11-25/basic/authorization) and [Spring Authorization Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/authorization-server/getting-started.html).

**Debugging.** MockMvc needed real query and form parameters. The Spring JDBC mapper rejected an unsupported immutable list, so the audience now uses its supported ArrayList representation. The framework's protocol exemption also skipped CSRF on consent. An explicit CsrfFilter now guards that browser POST. Tests cover missing CSRF, cross-browser submission, denial, stale state, wrong verifier, replay and revoked refresh.

**Review.** What is PKCE for? Binding the code to the initiating client. Can another tab change the requested permissions in a URL? The form reads the server's saved choices. Does approval reveal the browser cookie? No, the client receives a short-lived code.

**Checked** — Eleven backend checks, Angular lint and production build passed.
