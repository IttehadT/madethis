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
        String id=site.local ? "local-lab" : env.getRequiredProperty("MCP_CLIENT_ID");
        String callback=site.local ? "http://127.0.0.1:8765/callback" : env.getRequiredProperty("MCP_REDIRECT_URI");
        URI uri=URI.create(callback);
        if (!id.matches("[A-Za-z0-9_-]{3,64}") || uri.getHost()==null || uri.getFragment()!=null
                || uri.getUserInfo()!=null || uri.getQuery()!=null || !site.local && !"https".equals(uri.getScheme()))
            throw new IllegalStateException("Invalid MCP client registration");
        String hash;
        if (site.local) {
            var file=Path.of(".local","mcp-client.key");
            boolean test=env.getProperty("MCP_TEST_KEYS",Boolean.class,false);
            if (!test && !Files.exists(file)) {
                var random=new Base64StringKeyGenerator(Base64.getUrlEncoder().withoutPadding(),32);
                Files.writeString(file,random.generateKey(),StandardOpenOption.CREATE_NEW);
            }
            String secret=test ? "synthetic-client-fixture" : Files.readString(file);
            hash=PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(secret);
        } else {
            hash=env.getRequiredProperty("MCP_CLIENT_SECRET_HASH");
            if (!hash.startsWith("{bcrypt}")) throw new IllegalStateException("MCP requires a bcrypt client hash");
        }
        var client=RegisteredClient.withId(id).clientId(id).clientName(id).clientSecret(hash)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .redirectUri(callback).scopes(scopes->scopes.addAll(McpSite.SCOPES))
                .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build())
                .tokenSettings(TokenSettings.builder().authorizationCodeTimeToLive(Duration.ofMinutes(2))
                        .accessTokenTimeToLive(Duration.ofMinutes(10)).refreshTokenTimeToLive(Duration.ofDays(7))
                        .reuseRefreshTokens(false).build()).build();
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
            var auth=Objects.requireNonNull(context.getAuthorization());
            context.getJwsHeader().keyId(site.key.getKeyID());
            // fix: Spring's JDBC security mapper allows ArrayList when reading stored JWT claims.
            context.getClaims().subject(auth.getPrincipalName()).audience(new ArrayList<>(List.of(site.resource)))
                    .claim("grant",auth.getId()).claim("scope",new LinkedHashSet<>(context.getAuthorizedScopes()));
        };
    }
}
