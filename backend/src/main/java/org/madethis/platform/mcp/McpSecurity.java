/*
 * This chain runs before the dashboard's cookie authentication.
 * It accepts a bearer token on the exact MCP route and nothing else.
 * A public metadata request tells clients where to obtain authorization.
 * The decoder checks the signature, issuer, lifetime and intended audience.
 * PostgreSQL then decides whether the account still allows this grant.
 * Each request repeats those checks, including discovery of the tools.
 * Token values and private signing material never appear in responses.
 */
package org.madethis.platform.mcp;

import java.time.Instant;
import java.util.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;

@RestController
@ConditionalOnProperty(name="spring.ai.mcp.server.enabled",havingValue="true")
class McpSecurity {
    private final McpSite site;
    private final JdbcTemplate db;
    private static final String METADATA="/.well-known/oauth-protected-resource";
    private final Map<String,Integer> calls=new HashMap<>();
    private long minute;

    McpSecurity(McpSite site,JdbcTemplate db) {
        this.site=site;
        this.db=db;
    }

    @GetMapping({METADATA,METADATA+"/mcp"})
    Map<String,Object> discovery() {
        return Map.of("resource",site.resource,"authorization_servers",List.of(site.issuer),
                "scopes_supported",McpSite.SCOPES,"bearer_methods_supported",List.of("header"));
    }

    /** A different application can issue a correctly signed token intended for another resource. */
    @Bean
    JwtDecoder mcpDecoder() throws Exception {
        var decoder=NimbusJwtDecoder.withPublicKey(site.key.toRSAPublicKey()).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(site.issuer),
                this::validate));
        return decoder;
    }

    private OAuth2TokenValidatorResult validate(Jwt jwt) {
        var invalid=OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        try {
            if (!List.of(site.resource).equals(jwt.getAudience()) || jwt.getExpiresAt()==null ||
                    !jwt.getExpiresAt().isAfter(Instant.now()) || jwt.getIssuedAt()==null ||
                    jwt.getExpiresAt().isAfter(jwt.getIssuedAt().plusSeconds(600)) ||
                    !site.key.getKeyID().equals(jwt.getHeaders().get("kid"))) return invalid;
            var scopes=jwt.getClaimAsStringList("scope"); // Decode the list signed by our issuer.
            if (scopes==null || scopes.isEmpty() || !McpSite.SCOPES.containsAll(scopes)) return invalid;
            var owner=UUID.fromString(jwt.getSubject()); // A client cannot override the subject in tool arguments.
            var grant=UUID.fromString(jwt.getClaimAsString("grant"));
            // Re-read the actual consent. A signed token issued before a scope was removed must fail now.
            // PostgreSQL's <@ asks whether every requested permission is in the approved set.
            var allowed=db.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM platform.access_grants g JOIN platform.users u ON g.user_id=u.id
                        JOIN oauth2_authorization a ON a.connection=g.id AND a.principal_name=u.id::text
                        WHERE g.id=? AND g.user_id=? AND g.kind='MCP' AND g.expires_at>now()
                        AND a.registered_client_id=? AND string_to_array(?,',') <@ string_to_array(a.authorized_scopes,',')
                        AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL)
                    """,Boolean.class,grant,owner,site.clientId,String.join(",",scopes));
            return Boolean.TRUE.equals(allowed) ? OAuth2TokenValidatorResult.success() : invalid;
        } catch (IllegalArgumentException | NullPointerException malformed) { return invalid; }
    }

    /** Apply a bounded per-owner limit. A single token cannot exceed its owner's allowance. */
    synchronized boolean admit(String subject,int limit) {
        long window=System.currentTimeMillis()/60000; // Integer division groups all requests in one UTC minute.
        if (minute!=window) { calls.clear(); minute=window; }
        // Bound memory even when many different peers arrive at once.
        if (calls.size()>=2048 && !calls.containsKey(subject)) return false;
        return calls.merge(subject,1,Integer::sum)<=limit; // Start at one or add one atomically under the method lock.
    }

    /** One guard also protects future OAuth endpoints from forged origin and forwarded authority. */
    OncePerRequestFilter boundary() {
        return new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain next)
                    throws IOException,ServletException {
                String origin=req.getHeader("Origin");
                if (!Collections.list(req.getHeaders("Host")).equals(List.of(site.host))
                        || req.getHeader("Forwarded")!=null || req.getHeader("X-Forwarded-Host")!=null
                        || origin!=null && !Collections.list(req.getHeaders("Origin")).equals(List.of(site.issuer))) {
                    res.setStatus(403);
                    return;
                }
                // update: Only authenticated tool calls need room for a full CV and its JSON-RPC envelope.
                int limit = "/mcp".equals(req.getRequestURI()) ? 256*1024 : 16384;
                if (req.getContentLengthLong()>limit || req.getRequestURI().length()>256
                        || req.getQueryString()!=null && req.getQueryString().length()>4096) {
                    res.setStatus(413);
                    return;
                }
                if (!admit("peer-"+req.getRemoteAddr(),180)) {
                    res.setStatus(429);
                    return;
                }
                next.doFilter(req,res);
            }
        };
    }

    // fix: Keep metadata outside Spring's resource-server filter. Its generic discovery
    // response would otherwise run before the installation-specific MVC handler.
    @Bean
    @Order(3)
    SecurityFilterChain metadata(HttpSecurity http) throws Exception {
        return http.securityMatcher(METADATA,METADATA+"/mcp","/.well-known/oauth-authorization-server")
                .addFilterBefore(boundary(),SecurityContextHolderFilter.class)
                .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(r->r.anyRequest().permitAll()).build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain mcp(HttpSecurity http,JwtDecoder decoder) throws Exception {
        org.springframework.security.web.AuthenticationEntryPoint challenge=(req,res,denied)->{
            res.setHeader("WWW-Authenticate","Bearer resource_metadata=\""+site.issuer+METADATA+"/mcp\"");
            res.setStatus(401); // A client can now discover the correct issuer.
        };
        return http.securityMatcher("/mcp")
                .addFilterBefore(boundary(),SecurityContextHolderFilter.class)
                .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c->c.disable()).csrf(c->c.disable()) // This chain cannot authenticate via cookies.
                .oauth2ResourceServer(o->o.jwt(j->j.decoder(decoder)).authenticationEntryPoint(challenge))
                .exceptionHandling(e->e.authenticationEntryPoint(challenge))
                .authorizeHttpRequests(r->r.anyRequest().authenticated()).build();
    }
}
