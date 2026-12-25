/*
 * Test the public response at the HTTP boundary with the real database.
 * The test name is held, so there is no real owner or user data.
 * A transaction rolls the synthetic row back at the end of the example.
 * Strict JSON comparison fails if a future edit leaks an extra field.
 * BrowserSessionTest freezes time while checking the search budget.
 * No test needs credentials or a live DNS provider.
 * The browser suite separately exercises the visible feedback.
 */
package org.madethis.platform.claim; // Same feature under test.

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get; // Build a read.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*; // Verify status and JSON.

import org.junit.jupiter.api.Test; // Each method below is a separate test.
import org.madethis.platform.PostgresIntegrationTest; // Start the shared test installation.
import org.springframework.beans.factory.annotation.Autowired; // Inject test collaborators.
import org.springframework.jdbc.core.simple.JdbcClient; // Prepare one private record.
import org.springframework.test.json.JsonCompareMode; // Require an exact set of fields.
import org.springframework.test.web.servlet.MockMvc; // Run the Spring filter chain.
import org.springframework.transaction.annotation.Transactional; // Undo the fixture automatically.

class HandleSearchTest extends PostgresIntegrationTest {
    @Autowired MockMvc mvc; // Spring supplies the simulated client.
    @Autowired JdbcClient db; // Connect to the dedicated test database.
    private static final String SEARCH = "/api/v1/handles/availability"; // All examples use the same route.

    @Test @Transactional // Roll back the inserted row even if an assertion fails.
    void publicSearchHasNoOwnerOrStatusDetails() throws Exception {
        // Arrange a held name. An unrelated visitor must see only unavailability.
        db.sql("INSERT INTO platform.handles(handle,status,hold_until) VALUES('held-01','HELD',now()+interval '1 day')").update();
        mvc.perform(get(SEARCH).header("Host","profiles.test:8080").param("handle"," Held-01 "))
                .andExpect(status().isOk()).andExpect(content().json("""
                        {"valid":true,"handle":"held-01","available":false}
                        """, JsonCompareMode.STRICT)); // No private fields.
        mvc.perform(get(SEARCH).header("Host","profiles.test:8080").param("handle","ADMIN"))
                .andExpect(content().json("""
                        {"valid":false,"handle":null,"available":false}
                        """, JsonCompareMode.STRICT)); // Do not echo a rejected name.
        mvc.perform(get(SEARCH).header("Host","profiles.test:8080").param("handle","First","Second"))
                .andExpect(status().isBadRequest()); // Ambiguous request.
        mvc.perform(get(SEARCH).header("Host","profiles.test:8080").param("handle"," Free-01 "))
                .andExpect(jsonPath("$.available").value(true)).andExpect(header().doesNotExist("Set-Cookie"));
    }
}
