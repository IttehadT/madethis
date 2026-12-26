/*
 * Spring Authorization Server owns authorization codes, PKCE and token generation.
 * One operator-registered confidential client has one exact callback URI.
 * The native client reads its own randomly generated local credential from disk.
 * Production uses an operator-supplied bcrypt hash and a reviewed HTTPS redirect.
 * Consent applies to a single connection. Never silently inherit a past approval.
 * JWTs last ten minutes, use one audience and identify a revocable grant.
 * A refresh replaces its predecessor and cannot outlive the parent grant.
 */
package org.madethis.platform.mcp;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.*;
import com.nimbusds.jose.proc.SecurityContext;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.keygen.Base64StringKeyGenerator;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.security.oauth2.server.authorization.settings.*;
import org.springframework.security.oauth2.server.authorization.token.*;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="spring.ai.mcp.server.enabled",havingValue="true")
class McpOAuth {
    private final McpSite site;
    McpOAuth(McpSite site) { this.site=site; }

    @Bean
    RegisteredClientRepository clients(Environment env) throws Exception {
        String id=site.clientId; // Settings shows the exact same registration.
        String callback=site.local ? "http://127.0.0.1:8765/callback" : env.getRequiredProperty("MCP_REDIRECT_URI"); // A single exact callback is registered.
        URI uri=URI.create(callback); // Parse once before validating its components.
        if (!id.matches("[A-Za-z0-9_-]{3,64}") || uri.getHost()==null || uri.getFragment()!=null // Disallow ambiguous names and redirects with embedded data.
                || uri.getUserInfo()!=null || uri.getQuery()!=null || !site.local && !"https".equals(uri.getScheme()))
            throw new IllegalStateException("Invalid MCP client registration");
        String hash;
        if (site.local) {
            var file=Path.of(".local","mcp-client.key"); // Only the Node client reads the lab secret.
            boolean test=env.getProperty("MCP_TEST_KEYS",Boolean.class,false); // The test fixture never writes to this file.
            if (!test && !Files.exists(file)) { // The native client must retain its credential across restarts.
                var random=new Base64StringKeyGenerator(Base64.getUrlEncoder().withoutPadding(),32); // Generate 32 random bytes using Spring's generator.
                Files.writeString(file,random.generateKey(),StandardOpenOption.CREATE_NEW); // CREATE_NEW fails if another process won the race.
            }
            String secret=test ? "synthetic-client-fixture" : Files.readString(file); // The fixed value is confined to integration tests.
            hash=PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(secret); // Store a salted hash in the registered client.
        } else {
            hash=env.getRequiredProperty("MCP_CLIENT_SECRET_HASH"); // Production only needs the encoded verifier.
            if (!hash.startsWith("{bcrypt}")) throw new IllegalStateException("MCP requires a bcrypt client hash");
        }
        var client=RegisteredClient.withId(id).clientId(id).clientName(id).clientSecret(hash) // A builder collects Spring's registration settings.
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC) // Require the client secret on exchange.
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE) // The browser returns a temporary code.
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN) // The client may renew within its grant.
                .redirectUri(callback).scopes(scopes->scopes.addAll(McpSite.SCOPES)) // The lambda adds only supported permissions.
                .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build()) // Require both PKCE and consent.
                .tokenSettings(TokenSettings.builder().authorizationCodeTimeToLive(Duration.ofMinutes(2)) // Bound the time to redeem a code.
                        .accessTokenTimeToLive(Duration.ofMinutes(10)).refreshTokenTimeToLive(Duration.ofDays(7)) // The grant deadline still caps renewal.
                        .reuseRefreshTokens(false).build()).build(); // Rotate the credential after each exchange.
        return new InMemoryRegisteredClientRepository(client); // Rebuild the fixed registration from configuration.
    }

    @Bean
    McpAuthorizations authorizations(RegisteredClientRepository clients,JdbcTemplate db,HttpServletRequest request) {
        return new McpAuthorizations(clients,db,request);
    }

    @Bean
    OAuth2AuthorizationConsentService consentPerConnection() {
        // The authorization row persists approved scopes. A fresh connection starts with none.
        return new OAuth2AuthorizationConsentService() {
            public void save(OAuth2AuthorizationConsent consent) { /* No permission shared across grants. */ }
            public void remove(OAuth2AuthorizationConsent consent) { /* No shared permission to remove. */ }
            public OAuth2AuthorizationConsent findById(String client,String name) { return null; }
        };
    }

    @Bean
    AuthorizationServerSettings issuer() {
        return AuthorizationServerSettings.builder().issuer(site.issuer).build();
    }

    @Bean
    JWKSource<SecurityContext> signingKeys() {
        return new ImmutableJWKSet<>(new JWKSet(site.key)); // Spring publishes only the public portion.
    }

    @Bean
    OAuth2TokenCustomizer<JwtEncodingContext> claims() {
        return context->{
            var auth=Objects.requireNonNull(context.getAuthorization()); // The stored authorization owns the connection ID.
            context.getJwsHeader().keyId(site.key.getKeyID()); // Identify the public key required for verification.
            // fix: Spring's JDBC security mapper allows ArrayList when reading stored JWT claims.
            context.getClaims().subject(auth.getPrincipalName()).audience(new ArrayList<>(List.of(site.resource)))
                    .claim("grant",auth.getId()).claim("scope",new LinkedHashSet<>(context.getAuthorizedScopes())); // Carry the exact connection and authorized subset.
        };
    }
}
