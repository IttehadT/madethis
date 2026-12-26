/*
 * All database integration tests inherit these settings.
 * Spring starts the application with a fictional identity and no real providers.
 * The default path asks Testcontainers to start a temporary PostgreSQL server.
 * The explicit local switch instead selects an existing isolated database on this PC.
 * Loopback means the server is reached on this computer, without a hosting account.
 * Flyway installs the schema on either path. The same tests run against both.
 * The development preview uses a different database so tests can clean up safely.
 */
package org.madethis.platform; // Keep common test setup visible to the feature test packages.

import org.springframework.boot.test.context.SpringBootTest; // Starts the application context for integration tests.
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc; // Prepares the in-memory HTTP test client.
// Registers properties whose values become known during test startup.
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource; // Marks a static method that runs before the context is built.
import org.testcontainers.postgresql.PostgreSQLContainer; // Starts the database container for the default CI path.

/**
 * All database tests inherit the same synthetic installation and Spring context.
 * Flyway runs the real migrations before a test can acquire a pooled connection.
 */
@SpringBootTest(properties = { // The braces after properties hold a list of key=value strings.
    // Local test domain with the text logo selected.
    "MAIL_TEST_INGRESS=true", "MAIL_WORKER_SHARED_SECRET=synthetic-worker-proof-for-mockmvc-only", // Only test contexts.
    "PLATFORM_SCHEDULE=false", // update: Tests drive both mail and DNS jobs one at a time.
    "APP_ENV=local", "BASE_DOMAIN=profiles.test", "BRAND_NAME=Example", "BRAND_LOGO=",
    // Also cover system color mode and the opaque fallback.
    "COLOR_MODE=system", "GLASS_MODE=solid", "AUTHOR_NAME=Example Maintainer",
    // update: Synthetic attribution and a disposable signing key for the local MCP lab.
    "AUTHOR_HANDLE=maintainer", "REPOSITORY_NAME=profiles", "MCP_LOCAL=true", "MCP_TEST_KEYS=true"
})
@AutoConfigureMockMvc // Exercise the real MVC security filters without opening a network port.
public abstract class PostgresIntegrationTest { // abstract defines a base class. Concrete subclasses provide the actual tests.
    /** CI creates a disposable database. The explicit local fallback cannot target a remote host. */
    @DynamicPropertySource // Resolve database settings before Spring creates the connection pool.
    static void database(DynamicPropertyRegistry properties) { // static allows setup to run before any test object exists.
        properties.add("CV_MEDIA_DIR", () -> "target/test-photos"); // Test bytes must never reach the preview volume.
        if ("true".equals(System.getenv("USE_LOCAL_TEST_POSTGRES"))) { // An absent variable takes the default container path.
            // An empty-argument lambda supplies the fixed test URL.
            properties.add("DB_URL", () -> "jdbc:postgresql://127.0.0.1:55438/madethis_test");
            properties.add("DB_USER", () -> "madethis_local"); // This role belongs to the isolated dev cluster.
            // Public synthetic fixture password only. Never use it outside local tests.
            properties.add("DB_PASSWORD", () -> "local_demo_only");
            return; // End setup here so the local path never starts Docker.
        }
        // Choose the pinned PostgreSQL image when there is no local override.
        var database = new PostgreSQLContainer("postgres:18.7-bookworm");
        database.start(); // Wait for a working database before asking for connection details.
        properties.add("DB_URL", database::getJdbcUrl); // :: passes the method itself to the registry for later evaluation.
        properties.add("DB_USER", database::getUsername); // Use the test container's own user.
        properties.add("DB_PASSWORD", database::getPassword); // Read its temporary password only when Spring asks for it.
    }
}
