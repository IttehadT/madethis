/*
 * Browser approval and machine exchange have different trust boundaries.
 * The browser proves its live account and submits a CSRF-protected form.
 * The client authenticates separately with HTTP Basic plus a PKCE verifier.
 * Both requests must target this exact MCP resource.
 * Restrict the callback, grant types and requested permissions before redirecting.
 * Lock one authorization row during an exchange so a simultaneous replay waits.
 * Spring handles code verification, token generation and OAuth error responses.
 */
package org.madethis.platform.mcp;

import java.util.*;
import java.io.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.madethis.platform.auth.AccountSessions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;

@RestController
@ConditionalOnProperty(name="spring.ai.mcp.server.enabled",havingValue="true")
class OAuthBoundary {
    private final McpSite site;
    private final McpSecurity guard; // Apply the same host, origin and size limits as the MCP resource.
    private final AccountSessions sessions; // Browser authorization requires a live dashboard session.
    private final RegisteredClientRepository clients;
    private final McpAuthorizations authorizations;
    private final JdbcTemplate db;
    private final TransactionTemplate tx; // A transaction can cover the rest of a servlet filter chain.

    OAuthBoundary(McpSite site,McpSecurity guard,AccountSessions sessions,RegisteredClientRepository clients,
                  McpAuthorizations authorizations,JdbcTemplate db,TransactionTemplate tx) {
        this.site=site;
        this.guard=guard;
        this.sessions=sessions;
        this.clients=clients;
        this.authorizations=authorizations;
        this.db=db;
        this.tx=tx;
    }

    /** Settings needs only public connection instructions. Keys stay on the server. */
    @GetMapping("/api/v1/me/connections")
    Map<String,Object> setup() {
        return Map.of("resource",site.resource,"client",site.clientId,"local",site.local);
    }

    /** Angular receives only the client identity and authorized choices, never OAuth credentials. */
    @GetMapping("/api/v1/me/connections/approval")
    Map<String,Object> approval(@org.springframework.security.core.annotation.AuthenticationPrincipal
                                AccountSessions.Member browser,@RequestParam String state) {
        var pending=authorizations.review(browser,state); // Look up the original browser-bound request.
        if (pending==null) throw new org.springframework.web.server.ResponseStatusException( // Use the same reply for unknown and expired requests.
                org.springframework.http.HttpStatus.NOT_FOUND);
        org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest original=
                pending.getAttribute(org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest.class.getName()); // Spring retained the requested permissions before the redirect.
        return Map.of("client",original.getClientId(),"scopes",original.getScopes(),"resource",site.resource);
    }

    @GetMapping("/.well-known/oauth-authorization-server")
    Map<String,Object> metadata() {
        return Map.of("issuer",site.issuer,"authorization_endpoint",site.issuer+"/oauth2/authorize",
                "token_endpoint",site.issuer+"/oauth2/token","jwks_uri",site.issuer+"/oauth2/jwks",
                "response_types_supported",List.of("code"),"code_challenge_methods_supported",List.of("S256"),
                "grant_types_supported",List.of("authorization_code","refresh_token"),
                "scopes_supported",McpSite.SCOPES,"token_endpoint_auth_methods_supported",List.of("client_secret_basic"));
    }

    @Bean
    @Order(4)
    SecurityFilterChain oauth(HttpSecurity http) throws Exception {
        // fix: The server configurer exempts protocol endpoints from the ordinary CSRF chain.
        // Explicitly check the consent form against the same browser token used by the dashboard.
        var consent=new CsrfFilter(new HttpSessionCsrfTokenRepository()); // Use the dashboard session's existing CSRF proof.
        consent.setRequireCsrfProtectionMatcher(req->req.getRequestURI().equals("/oauth2/authorize") // Only a decision submitted by the browser requires this proof.
                && req.getMethod().equals("POST"));
        return http.oauth2AuthorizationServer(server->server
                        .authorizationEndpoint(config->config.consentPage(site.issuer+"/account/connect"))) // Angular renders the approval form.
                .securityMatcher("/oauth2/authorize","/oauth2/token","/oauth2/jwks")
                .addFilterBefore(guard.boundary(),SecurityContextHolderFilter.class) // Reject an invalid host before accessing a session.
                .addFilterAfter(new Proof(),SecurityContextHolderFilter.class) // Now the authenticated browser is available to Proof.
                .requestCache(cache->cache.disable())
                .csrf(csrf->csrf.disable()).addFilter(consent) // Replace the default exemption with the explicit consent filter.
                .authorizeHttpRequests(r->r.anyRequest().authenticated()).build();
    }

    private static void invalid(HttpServletResponse response,String error) throws IOException {
        response.setStatus(400);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\""+error+"\"}"); // Only fixed codes, never raw parameters.
    }

    private static String one(HttpServletRequest request,String key) {
        var values=request.getParameterValues(key); // Check for duplicated protocol parameters.
        return values!=null && values.length==1 ? values[0] : ""; // An absent or repeated value fails the caller's validation.
    }

    private class Proof extends OncePerRequestFilter {
        @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain next)
                throws IOException,ServletException {
            String path=req.getRequestURI(); // Route using the path, never a query parameter.
            if (path.equals("/oauth2/jwks") && req.getMethod().equals("GET")) { next.doFilter(req,res); return; }
            boolean post=req.getMethod().equals("POST"); // Decisions and token exchanges are POSTs.
            if (post && (req.getContentLengthLong()<0 || req.getQueryString()!=null || req.getContentType()==null || // Require a bounded form body without query ambiguity.
                    !req.getContentType().split(";")[0].equalsIgnoreCase("application/x-www-form-urlencoded"))) {
                invalid(res,"invalid_request");
                return;
            }
            if (path.equals("/oauth2/token") && post) {
                if (!site.resource.equals(one(req,"resource"))) { invalid(res,"invalid_target"); return; } // Never issue tokens intended for another API.
                String type=one(req,"grant_type"); // Choose between the initial code and a rotating refresh token.
                if (!Set.of("authorization_code","refresh_token").contains(type)
                        || req.getHeader("Cookie")!=null || req.getHeader("Authorization")==null) {
                    invalid(res,"invalid_request");
                    return;
                }
                String credential=one(req,type.equals("refresh_token")?"refresh_token":"code"); // Lock only the credential for the selected flow.
                if (credential.isEmpty() || credential.length()>2048) { invalid(res,"invalid_grant"); return; }
                // A competing exchange waits for the first redemption of this single-use credential.
                tx.executeWithoutResult(status->{ // The lambda runs before the database locks are released.
                    db.queryForList("""
                            SELECT id FROM oauth2_authorization WHERE authorization_code_value=? OR refresh_token_value=?
                            FOR UPDATE
                            """,String.class,credential,credential);
                    try { next.doFilter(req,res); } // Let Spring verify and consume the credential inside the transaction.
                    catch (IOException | ServletException failure) { throw new IllegalStateException("OAuth exchange failed"); }
                });
                return;
            }
            if (!path.equals("/oauth2/authorize")) { invalid(res,"invalid_request"); return; }
            var original=SecurityContextHolder.getContext(); // Preserve the dashboard authentication for the remaining browser session.
            if (!sessions.live(original.getAuthentication())) { // Reject expired accounts and stale sessions.
                if (post) res.setStatus(401);
                else res.sendRedirect(site.issuer+"/account/login");
                return;
            }
            var member=(AccountSessions.Member)original.getAuthentication().getPrincipal(); // Use only the principal checked immediately above.
            // Use the same account lock for consent, its one-time state and the connection cap.
            // A second approval waits and then sees that the first request consumed the state.
            tx.executeWithoutResult(status->{ // The lambda runs before the database locks are released.
                sessions.lockAndCheck(member); // Browser ownership can change while waiting for the lock.
                try { authorize(req,res,next,member,original,post); }
                catch (IOException | ServletException failure) { throw new IllegalStateException("Consent failed"); }
            });
        }

        private void authorize(HttpServletRequest req,HttpServletResponse res,FilterChain next,
                               AccountSessions.Member member,org.springframework.security.core.context.SecurityContext original,
                               boolean post) throws IOException,ServletException {
            var client=clients.findByClientId(one(req,"client_id")); // Only an exact registration can receive a code.
            String state=one(req,"state"); // Bind the callback or decision to the flow that started it.
            if (client==null || state.isBlank() || state.length()>256) { invalid(res,"invalid_request"); return; }
            if (post) { // A submitted decision must match the pending browser state.
                if (!site.issuer.equals(req.getHeader("Origin")) || req.getParameter("response_type")!=null ||
                        !authorizations.pending(member,state)) { res.setStatus(403); return; }
            } else {
                if (!req.getMethod().equals("GET") || !site.resource.equals(one(req,"resource"))) {
                    invalid(res,"invalid_target");
                    return;
                }
                if (!client.getRedirectUris().contains(one(req,"redirect_uri")) || !"code".equals(one(req,"response_type"))
                        || !"S256".equals(one(req,"code_challenge_method"))
                        || !one(req,"code_challenge").matches("[A-Za-z0-9_-]{43}")) {
                    invalid(res,"invalid_request");
                    return;
                }
                if (!McpSite.SCOPES.containsAll(List.of(one(req,"scope").split(" ")))) { // Reject unavailable permissions before opening consent.
                    invalid(res,"invalid_scope");
                    return;
                }
                if (db.queryForObject("SELECT count(*) FROM oauth2_authorization WHERE principal_name=?", // Count pending and active authorizations under the account lock.
                        Integer.class,member.owner().toString())>=12) { res.setStatus(429); return; }
            }
            // Store only a standard Spring principal in the authorization. Restore the browser afterward.
            req.setAttribute("mcp.browser",member); // Server-only handoff to the authorization store.
            var scoped=SecurityContextHolder.createEmptyContext(); // Keep the temporary OAuth principal separate from the saved session.
            scoped.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(member.owner().toString(),null,List.of()));
            SecurityContextHolder.setContext(scoped); // Use this identity until the chain returns.
            try { next.doFilter(req,res); } // Let Spring verify and consume the credential inside the transaction.
            finally { SecurityContextHolder.setContext(original); } // Restore it even when Spring rejects the request.
        }
    }
}
