package org.madethis.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Exercise the real security filters, MVC and migrated database in one Spring context. */
class FoundationTest extends PostgresIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;

    @Test
    void migrationIsAppliedOnceAndHealthIsPrivate() throws Exception {
        // update: A restart must leave both the namespace and the identity migration applied once.
        assertThat(jdbc.queryForObject("show server_version_num", Integer.class)).isBetween(180000, 189999);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM flyway_schema_history
                WHERE version IN ('1', '2') AND success
                """, Integer.class)).isEqualTo(2);

        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health").with(request -> {
            request.setRemoteAddr("192.0.2.1");
            return request;
        })).andExpect(status().isForbidden());
    }

    @Test
    void publicResponseContainsOnlyTheContract() throws Exception {
        mvc.perform(get("/api/v1/config").header("Host", "profiles.test:8080"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"baseDomain":"profiles.test","brandName":"Example","logoUrl":null,
                         "colorMode":"system","glassMode":"solid","authorName":"Example Maintainer",
                         "authorUrl":"https://github.com/maintainer",
                         "repositoryUrl":"https://github.com/maintainer/profiles"}
                        """, org.springframework.test.json.JsonCompareMode.STRICT));
        mvc.perform(get("/api/v1/brand-logo").header("Host", "profiles.test:8080"))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsUntrustedHostsAndUndeclaredRoutes() throws Exception {
        for (String host : new String[]{"a.profiles.test:8080", "profiles.test.evil:8080", "profiles.test:42"}) {
            mvc.perform(get("/api/v1/config").header("Host", host)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/config").header("Host", "profiles.test:8080")
                .header("X-Forwarded-Host", "other.test")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/me")).andExpect(status().isForbidden());
    }

    @Test
    void transportIsDiscoveredButAnonymousCallsFailEvenWithCsrf() throws Exception {
        // Checking the router separately prevents a missing starter from looking like protection.
        assertThat(context.containsBean("webMvcStreamableServerRouterFunction")).isTrue();
        mvc.perform(post("/mcp").with(csrf()).contentType("application/json")
                .content("""
                        {"jsonrpc":"2.0","method":"tools/list","id":1}
                        """)).andExpect(status().isForbidden());
    }
}
