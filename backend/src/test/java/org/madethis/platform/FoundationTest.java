/*
 * These tests verify the pieces every feature depends on.
 * JUnit runs each @Test against the shared PostgreSQL setup.
 * MockMvc makes requests through Spring without opening a browser.
 * The first example checks repeatable startup and private readiness.
 * The second treats any extra field in the public response as a test failure.
 * Other examples reject unexpected hosts and anonymous MCP access.
 * A test must exercise its intended rule even when other checks also deny access.
 */
package org.madethis.platform; // The shared database test base is in this package.

import static org.assertj.core.api.Assertions.assertThat; // A static import brings assertThat into scope.
// Generate a valid CSRF proof solely for a test request.
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get; // Build an HTTP read.
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post; // Build an HTTP write.
// Import the status and response verification helpers.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.flywaydb.core.Flyway; // Applies and verifies versioned SQL migrations.
import org.junit.jupiter.api.Test; // Identifies test methods.
import org.springframework.beans.factory.annotation.Autowired; // Spring fills in these test fields.
import org.springframework.context.ApplicationContext; // Lets the test verify which Spring beans were registered.
import org.springframework.jdbc.core.JdbcTemplate; // Executes small SQL queries against the test database.
import org.springframework.test.web.servlet.MockMvc; // Simulates web requests inside the Spring application.

/** Exercise the real security filters, MVC and migrated database in one Spring context. */
class FoundationTest extends PostgresIntegrationTest { // extends inherits the synthetic installation and database setup.
    @Autowired MockMvc mvc; // Run requests through the security chain.
    @Autowired ApplicationContext context; // Inspect the registered transport bean.
    @Autowired JdbcTemplate jdbc; // Query the server and migration history.
    @Autowired Flyway flyway; // Re-run migration to simulate startup.

    @Test // JUnit runs the method below.
    void migrationIsAppliedOnceAndHealthIsPrivate() throws Exception { // throws lets a failed request fail the test.
        // update: A restart must leave both the namespace and the identity migration applied once.
        // PostgreSQL encodes major version 18 in this interval.
        assertThat(jdbc.queryForObject("show server_version_num", Integer.class)).isBetween(180000, 189999);
        assertThat(flyway.migrate().migrationsExecuted).isZero(); // Reapplying a migrated schema must do no work.
        // The SQL text block counts successful history rows. WHERE selects versions 1 and 2.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM flyway_schema_history
                WHERE version IN ('1', '2') AND success
                """, Integer.class)).isEqualTo(2); // Read the count as an integer and expect both versions.

        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk()) // Request readiness from the default loopback peer.
                .andExpect(jsonPath("$.status").value("UP")); // Check the response body as well as the HTTP status.
        mvc.perform(get("/actuator/health").with(request -> { // Customize the request before dispatch.
            request.setRemoteAddr("192.0.2.1"); // Simulate an external client with a documentation address.
            return request; // Pass the modified request back to the builder.
        })).andExpect(status().isForbidden()); // An outside probe must be denied.
    }

    @Test // Check the complete public response contract.
    void publicResponseContainsOnlyTheContract() throws Exception { // Unexpected fields could leak private settings.
        mvc.perform(get("/api/v1/config").header("Host", "profiles.test:8080")) // Use the synthetic domain and local gateway port.
                .andExpect(status().isOk()) // Require HTTP 200 before inspecting the JSON.
                // The JSON below describes the complete test installation, including null for a missing logo.
                // STRICT rejects extra keys even if every intended key is present.
                .andExpect(content().json("""
                        {"baseDomain":"profiles.test","brandName":"Example","logoUrl":null,
                         "colorMode":"system","glassMode":"solid","authorName":"Example Maintainer",
                         "authorUrl":"https://github.com/maintainer",
                         "repositoryUrl":"https://github.com/maintainer/profiles"}
                        """, org.springframework.test.json.JsonCompareMode.STRICT));
        mvc.perform(get("/api/v1/brand-logo").header("Host", "profiles.test:8080")) // The fixture selected a text logo.
                .andExpect(status().isNotFound()); // There must be no file to serve.
    }

    @Test // Run the host and route denial cases.
    void rejectsUntrustedHostsAndUndeclaredRoutes() throws Exception { // Each negative request must fail closed.
        // Try a sibling, a suffix lookalike and an unexpected port.
        for (String host : new String[]{"a.profiles.test:8080", "profiles.test.evil:8080", "profiles.test:42"}) {
            // Always deny a host outside the configured set.
            mvc.perform(get("/api/v1/config").header("Host", host)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/config").header("Host", "profiles.test:8080") // Start with a valid Host to isolate header spoofing.
                // A forwarding override must cause rejection.
                .header("X-Forwarded-Host", "other.test")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/me")).andExpect(status().isForbidden()); // An undeclared route remains private.
    }

    @Test // Exercise the test-only MCP route.
    void transportIsDiscoveredButAnonymousCallsFailEvenWithCsrf() throws Exception { // CSRF proof alone never grants an identity.
        // Checking the router separately prevents a missing starter from looking like protection.
        // Confirm that the test transport exists before checking access.
        assertThat(context.containsBean("webMvcStreamableServerRouterFunction")).isTrue();
        // update: Supply a valid origin, host and CSRF header so route authorization is the remaining check.
        mvc.perform(post("/mcp").header("Host", "profiles.test:8080") // Approved main host.
                .header("Origin", "http://profiles.test:8080") // A matching browser origin.
                // Place the test token in the same header a browser uses. Send a JSON body.
                .with(csrf().asHeader()).contentType("application/json")
                // The request body asks the transport to list its tools.
                .content("""
                        {"jsonrpc":"2.0","method":"tools/list","id":1}
                        """)).andExpect(status().isForbidden()); // A client without authentication must remain blocked.
    }
}
