# MCP lab

Use the [build guide](BUILD.md#13-phase-7-mcp-lab). Local data is synthetic. External client connections are unverified. Read the [tests](../backend/src/test/java/org/madethis/platform/mcp/McpTest.java) alongside each example.

## 7.1 Authenticate every request

[McpSite](../backend/src/main/java/org/madethis/platform/mcp/McpSite.java) derives the issuer from the installation. Local development uses the permitted loopback exception at http://127.0.0.1:4200. [McpSecurity](../backend/src/main/java/org/madethis/platform/mcp/McpSecurity.java) exposes a public discovery document and a separate protected POST. A missing bearer token produces 401 with a metadata URL. The client can learn where to ask for permission without seeing private tools. Spring's generic metadata filter initially omitted the issuer, so the metadata endpoint now has its own chain. [Spring AI](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-server-boot-starter-docs.html) handles stateless Streamable HTTP. [Spring Security](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html) checks token signatures.

**Review.** Who issued the token? The configured issuer. Which service may use it? The single audience ending in /mcp. What if the grant was deleted? A valid signature still fails the database check.

**Checked** — Seven focused tests passed, including a real MCP initialize request, wildcard denial, discovery, expiry, wrong issuer, wrong audience and revocation.
