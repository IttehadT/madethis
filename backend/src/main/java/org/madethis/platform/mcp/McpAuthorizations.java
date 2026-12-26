/*
 * Spring Security persists its OAuth codes and token state through JDBC.
 * Wrap that implementation so the existing account revocation path still wins.
 * Each pending authorization belongs to the browser that started it.
 * Consent exchanges that link for a distinct seven-day MCP grant.
 * The grant ID is also the authorization ID embedded in the signed JWT.
 * Password resets and dashboard disconnects delete the grant and cascade.
 * No client-provided account identifier participates in these lookups.
 */
package org.madethis.platform.mcp;

import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.transaction.annotation.Transactional;

class McpAuthorizations implements OAuth2AuthorizationService {
    private final JdbcOAuth2AuthorizationService delegate; // Spring serializes and restores standard OAuth token state.
    private final JdbcTemplate db; // Use bound parameters to relate it to platform identities.
    private final HttpServletRequest request; // A scoped proxy resolves the current request on each call.

    McpAuthorizations(RegisteredClientRepository clients,JdbcTemplate db,HttpServletRequest request) {
        delegate=new JdbcOAuth2AuthorizationService(db,clients); // Pass the same database connection and client policy to Spring.
        this.db=db;
        this.request=request;
    }

    @Override // Implement the authorization service method Spring calls.
    @Transactional // Commit the OAuth row and its grant together.
    public void save(OAuth2Authorization authorization) {
        String id=authorization.getId(); // One identifier follows the whole authorization flow.
        var owner=UUID.fromString(authorization.getPrincipalName()); // Read the account from the authenticated principal.
        var member=(Member)request.getAttribute("mcp.browser"); // The browser filter sets this internal attribute.
        if (member==null) { // Client exchanges have no browser session.
            // Token exchange can update only a still-existing authorization. Never recreate revoked grants.
            if (live(id)==null) throw new OAuth2AuthenticationException("invalid_grant");
            delegate.save(authorization); // Let Spring persist the updated token state.
            return;
        }
        if (!member.owner().equals(owner)) throw new OAuth2AuthenticationException("access_denied"); // Reject a mismatched browser before writing anything.
        delegate.save(authorization); // All following writes share this transaction and roll back together.
        if (authorization.getToken(OAuth2AuthorizationCode.class)==null) { // No code yet means consent is still pending.
            db.update("UPDATE oauth2_authorization SET browser=? WHERE id=?",member.grant(),id); // Only this browser can decide.
            return;
        }
        var connection=UUID.fromString(id); // After approval, use the same UUID in the revocation list.
        db.update("""
                INSERT INTO platform.access_grants(id,user_id,kind,method)
                VALUES (?,?,'MCP','oauth')
                """,connection,owner);
        db.update("UPDATE oauth2_authorization SET browser=NULL,connection=? WHERE id=?",connection,id); // The grant now has its own lifetime.
    }

    private String live(String id) { // Look up only the opaque ID of a still-usable grant.
        return db.query("""
                SELECT a.id FROM oauth2_authorization a JOIN platform.access_grants g ON g.id=a.connection
                JOIN platform.users u ON u.id=g.user_id WHERE a.id=? AND g.expires_at>now()
                  AND g.kind='MCP' AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
                """,rs->rs.next()?rs.getString(1):null,id);
    }

    @Override public OAuth2Authorization findById(String id) { return delegate.findById(id); } // Implement the authorization service method Spring calls.

    @Override // Implement the authorization service method Spring calls.
    public OAuth2Authorization findByToken(String token,OAuth2TokenType type) {
        var auth=delegate.findByToken(token,type); // Ask Spring to locate a code, state or refresh token.
        if (auth==null) return null; // An unknown credential cannot be redeemed.
        if (request.getAttribute("mcp.browser") instanceof Member browser) {
            return pending(browser,token) ? auth : null; // A different browser cannot submit a stolen consent state.
        }
        return live(auth.getId())==null ? null : auth; // A deleted connection cannot be renewed.
    }

    /** Only the requesting browser may read the saved client and exact requested scopes. */
    OAuth2Authorization review(Member member,String state) {
        if (state==null || state.length()>256 || !pending(member,state)) return null; // Check ownership before loading any consent data.
        return delegate.findByToken(state,new OAuth2TokenType("state"));
    }

    boolean pending(Member browser,String state) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM oauth2_authorization
                    WHERE browser=? AND principal_name=? AND state=? AND pending_until>now())
                """,Boolean.class,browser.grant(),browser.owner().toString(),state));
    }

    @Override // Implement the authorization service method Spring calls.
    @Transactional // Commit the OAuth row and its grant together.
    public void remove(OAuth2Authorization authorization) {
        delegate.remove(authorization); // Denial consumes the pending consent.
        db.update("DELETE FROM platform.access_grants WHERE kind='MCP' AND id=?",UUID.fromString(authorization.getId()));
    }

    @Scheduled(fixedDelay=60000) // The authorization check enforces expiry independently of cleanup.
    @Transactional // Commit the OAuth row and its grant together.
    public void expire() {
        db.update("DELETE FROM oauth2_authorization WHERE browser IS NOT NULL AND pending_until<=now()");
        db.update("""
                DELETE FROM platform.access_grants WHERE kind='MCP' AND (expires_at<=now() OR id IN (
                    SELECT connection FROM oauth2_authorization WHERE connection IS NOT NULL
                    AND access_token_value IS NULL AND authorization_code_expires_at<=now()))
                """);
    }
}
