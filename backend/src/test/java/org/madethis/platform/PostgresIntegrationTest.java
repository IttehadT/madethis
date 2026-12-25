package org.madethis.platform;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * All database tests inherit the same synthetic installation and Spring context.
 * Flyway runs the real migrations before a test can acquire a pooled connection.
 */
@SpringBootTest(properties = {
    "APP_ENV=local", "BASE_DOMAIN=profiles.test", "BRAND_NAME=Example", "BRAND_LOGO=",
    "COLOR_MODE=system", "GLASS_MODE=solid", "AUTHOR_NAME=Example Maintainer",
    "AUTHOR_HANDLE=maintainer", "REPOSITORY_NAME=profiles", "spring.ai.mcp.server.protocol=STREAMABLE"
})
@AutoConfigureMockMvc
public abstract class PostgresIntegrationTest {
    /** CI creates a disposable database. The explicit local fallback cannot target a remote host. */
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        if ("true".equals(System.getenv("USE_LOCAL_TEST_POSTGRES"))) {
            properties.add("DB_URL", () -> "jdbc:postgresql://127.0.0.1:55438/madethis_test");
            properties.add("DB_USER", () -> "madethis_local");
            properties.add("DB_PASSWORD", () -> "local_demo_only");
            return;
        }
        var database = new PostgreSQLContainer("postgres:18.7-bookworm");
        database.start();
        properties.add("DB_URL", database::getJdbcUrl);
        properties.add("DB_USER", database::getUsername);
        properties.add("DB_PASSWORD", database::getPassword);
    }
}
