/*
 * A normal installation starts without external MCP access.
 * Override the lab flag before Spring chooses its conditional components.
 * The same PostgreSQL migrations still run for the dashboard.
 * No issuer, client registration or private key should be needed to start.
 * Test the actual routes so an accidental starter default cannot expose tools.
 * Also check that ordinary public configuration remains available.
 */
package org.madethis.platform.mcp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.madethis.platform.PostgresIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@TestPropertySource(properties="spring.ai.mcp.server.enabled=false") // Overrides the shared test profile.
class McpDisabledTest extends PostgresIntegrationTest {
    @Autowired MockMvc mvc; // Run the HTTP filter chain without a network listener.

    @Test
    void noOAuthRoutesOrToolsWhenDisabled() throws Exception {
        String host="127.0.0.1:4200"; // Use a valid host so host rejection cannot hide a route.
        mvc.perform(get("/api/v1/config").header("Host",host)).andExpect(status().isOk());
        for (String path : new String[]{"/.well-known/oauth-authorization-server",
                "/.well-known/oauth-protected-resource/mcp","/oauth2/jwks","/oauth2/authorize"}) {
            mvc.perform(get(path).header("Host",host)).andExpect(status().is4xxClientError());
        }
        mvc.perform(post("/mcp").header("Host",host)).andExpect(status().isForbidden()); // Default browser policy.
    }
}
