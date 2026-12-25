/*
 * Exercise real Spring authorization filters and the MCP HTTP router.
 * Synthetic principals own disposable rows in the PostgreSQL test database.
 * Nimbus signs local examples using the ephemeral test key.
 * Each negative test changes just one trust decision.
 * A forbidden wildcard, missing proof and expired token fail separately.
 * Never print bearer tokens or put them into tracked test configuration.
 * Later tests walk the full authorization flow using the same HTTP client.
 */
package org.madethis.platform.mcp;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*;
import java.time.Instant;
import org.junit.jupiter.api.*;
import org.madethis.platform.PostgresIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.oauth2.jwt.*;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.JWKSet;

class McpTest extends PostgresIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired McpSite site;
    @Autowired JwtDecoder decoder;
    private final UUID owner=UUID.randomUUID(), grant=UUID.randomUUID();

    @BeforeEach
    void setup() {
        db.update("INSERT INTO platform.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",owner,owner+"@example.test");
        db.update("INSERT INTO platform.access_grants(id,user_id,kind,method) VALUES (?,?,'MCP','fixture')",grant,owner);
    }

    @AfterEach
    void cleanup() {
        db.update("DELETE FROM platform.users WHERE id=?",owner);
    }

    String token(String issuer,String resource,int lifetime) {
        var encoder=new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(site.key)));
        var jwt=JwtClaimsSet.builder().subject(owner.toString()).issuer(issuer).audience(List.of(resource))
                .issuedAt(Instant.now().minusSeconds(5)).expiresAt(Instant.now().plusSeconds(lifetime))
                .claim("scope",List.of("profile:read")).claim("grant",grant.toString()).build();
        return encoder.encode(JwtEncoderParameters.from(jwt)).getTokenValue();
    }

    @Test
    void onlyTheMainHostCanDiscoverAndReachTheRouter() throws Exception {
        mvc.perform(get("/.well-known/oauth-protected-resource/mcp").header("Host",site.host))
                .andExpect(status().isOk()).andExpect(jsonPath("$.resource").value(site.resource))
                .andExpect(jsonPath("$.authorization_servers[0]").value(site.issuer));
        mvc.perform(post("/mcp").header("Host","other.profiles.test:8080")).andExpect(status().isForbidden());
        mvc.perform(post("/mcp").header("Host",site.host).header("Origin","https://other.test"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/mcp").header("Host",site.host)).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate","Bearer resource_metadata=\""+site.issuer+"/.well-known/oauth-protected-resource/mcp\""));
    }

    @Test
    void wrongAudienceIssuerExpiryAndRevokedGrantFail() {
        var valid=token(site.issuer,site.resource,300);
        assertThat(decoder.decode(valid).getSubject()).isEqualTo(owner.toString());
        for (var invalid:List.of(token(site.issuer,"https://other.test/mcp",300),
                token("https://other.test",site.resource,300),token(site.issuer,site.resource,-1))) {
            assertThatThrownBy(()->decoder.decode(invalid)).isInstanceOf(JwtException.class);
        }
        db.update("DELETE FROM platform.access_grants WHERE id=?",grant);
        assertThatThrownBy(()->decoder.decode(valid)).isInstanceOf(JwtException.class);
    }

    @Test
    void validGrantCanInitializeTheActualSpringAiTransport() throws Exception {
        String bearer=token(site.issuer,site.resource,300);
        mvc.perform(post("/mcp").header("Host",site.host).header("Authorization","Bearer "+bearer)
                .accept("application/json","text/event-stream").contentType("application/json")
                .content("""
                        {"jsonrpc":"2.0","method":"initialize","id":1,"params":{"protocolVersion":"2025-11-25",
                        "capabilities":{},"clientInfo":{"name":"local","version":"1"}}}
                        """)).andExpect(status().isOk()).andExpect(jsonPath("$.result.serverInfo.name").value("Example"));
    }
}
