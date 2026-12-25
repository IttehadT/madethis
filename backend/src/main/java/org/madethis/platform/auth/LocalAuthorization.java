/*
 * This component simulates the external parts of an authorization code flow.
 * It is available only with the local installation mode and never calls a provider.
 * Spring builds a state value and a PKCE challenge for the current browser session.
 * The fixture hands back an opaque one-use code for explicit approval or cancellation.
 * The callback must match the exact saved request within five minutes.
 * Spring's login provider handles the exchange with a local token client.
 * Our application keeps no provider credentials after obtaining the verified identity.
 */
package org.madethis.platform.auth; // Local-only provider boundary.

import java.time.Instant; // Bound the pending flow lifetime.
import java.util.UUID; // Generate an unpredictable local authorization code.

import jakarta.servlet.http.HttpServletRequest; // Session binding for the authorization request.
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty; // Exclude the simulator in production.
import org.springframework.http.HttpStatus; // Distinguish provider unavailability from bad credentials.
import org.springframework.security.authentication.AuthenticationProvider; // Standard Spring provider contract.
import org.springframework.security.core.AuthenticationException; // Convert invalid exchanges to safe failures.
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationProvider; // Authorization code login.
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationToken; // Transient proof.
import org.springframework.security.oauth2.client.registration.ClientRegistration; // Fixed local client details.
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository; // No external discovery.
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver; // Generates state and PKCE.
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers; // Standard PKCE support.
import org.springframework.security.oauth2.core.AuthorizationGrantType; // Only authorization code is allowed.
import org.springframework.security.oauth2.core.ClientAuthenticationMethod; // Public simulator client with PKCE.
import org.springframework.security.oauth2.core.OAuth2AccessToken; // Ephemeral provider credential type.
import org.springframework.security.oauth2.core.endpoint.*; // Spring's request, response and exchange records.
import org.springframework.stereotype.Component; // One shared adapter with per-session requests.
import org.springframework.web.server.ResponseStatusException; // Safe HTTP failure without response bodies.
import org.springframework.web.util.WebUtils; // Serialize claims on a single servlet session.

@Component
@ConditionalOnProperty(name = "APP_ENV", havingValue = "local")
class LocalAuthorization {
    record Challenge(String state, String code) {
        @Override public String toString() { return "[private challenge]"; } // Keep codes out of diagnostic text.
    }
    record Reply(String state, String code, boolean cancel) {
        @Override public String toString() { return "[private callback]"; } // Same protection on the return trip.
    }
    record Identity(String provider, String subject, String email, String action, AccountSessions.Member member) {}
    private record Pending(ClientRegistration client, OAuth2AuthorizationRequest request, String code, Instant deadline,
                           String action, AccountSessions.Member member, boolean alternate) {} // Bind intent and owner.
    private static final String KEY = LocalAuthorization.class.getName(); // One outstanding request per session.
    private final GitHubIdentity github; // Fixed server-owned GitHub fixture.

    private final GoogleIdentity google; // Local signed OpenID Connect issuer.

    LocalAuthorization(GitHubIdentity github, GoogleIdentity google) {
        this.google = google;
        this.github = github;
    }

    Challenge begin(String provider, String action, boolean alternate, AccountSessions.Member member, HttpServletRequest browser) {
        if (!"github".equals(provider) && !"google".equals(provider)) throw PasswordPolicy.invalid();
        boolean login = "login".equals(action);
        if (!login && !"reauth".equals(action) && !"link".equals(action)) throw PasswordPolicy.invalid();
        if (login != (member == null)) throw AccountSessions.denied(); // Settings require the existing owner.
        var client = ClientRegistration.withRegistrationId(provider)
                .clientId("local-" + provider).clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .scope("google".equals(provider) ? new String[]{"openid", "email"} : new String[]{"user:email"})
                .authorizationUri("https://provider.invalid/authorize").tokenUri("https://provider.invalid/token")
                .redirectUri("http://127.0.0.1:4200/account/login").build(); // No network round trip in simulation.
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(new InMemoryClientRegistrationRepository(client), "/authorize");
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        var request = resolver.resolve(browser, provider); // Spring creates an independent state and verifier.
        String code = UUID.randomUUID().toString(); // This synthetic code belongs only to the saved request.
        var pending = new Pending(client, request, code, Instant.now().plusSeconds(300), action, member, alternate);
        var session = browser.getSession();
        synchronized (WebUtils.getSessionMutex(session)) {
            session.setAttribute(KEY, pending); // A new intent supersedes an older unanswered one.
        }
        return new Challenge(request.getState(), code); // The PKCE verifier never enters this response.
    }

    Identity finish(Reply reply, AccountSessions.Member member, HttpServletRequest browser) {
        var session = browser.getSession();
        Pending saved;
        synchronized (WebUtils.getSessionMutex(session)) {
            saved = (Pending) session.getAttribute(KEY); // Only the initiating browser can retrieve this intent.
            session.removeAttribute(KEY); // Consume before validation to prevent concurrent replay.
        }
        if (saved == null || !java.util.Objects.equals(member, saved.member()) || !Instant.now().isBefore(saved.deadline())
                || !saved.request().getState().equals(reply.state()) || !saved.code().equals(reply.code())) {
            throw PasswordPolicy.invalid(); // Mismatched callback, changed session or replay.
        }
        if (reply.cancel()) return null; // A cancelled flow never reaches the account database.
        var response = OAuth2AuthorizationResponse.success(reply.code()).state(reply.state())
                .redirectUri(saved.request().getRedirectUri()).build(); // Use the registered callback only.
        var exchange = new OAuth2AuthorizationExchange(saved.request(), response);
        try {
            AuthenticationProvider provider = "google".equals(saved.client().getRegistrationId())
                    ? google.provider(token(exchange), (String) saved.request().getAdditionalParameters().get("nonce"), saved.alternate())
                    : new OAuth2LoginAuthenticationProvider(grant -> token(exchange).build(),
                            user -> saved.alternate() ? github.alternate() : github.localProfile());
            var result = (OAuth2LoginAuthenticationToken) provider.authenticate(
                    new OAuth2LoginAuthenticationToken(saved.client(), exchange)); // Spring checks the exchange.
            var user = result.getPrincipal(); // Consume the identity immediately and discard the access token.
            return new Identity(saved.client().getRegistrationId(), user.getName(), user.getAttribute("email"),
                    saved.action(), saved.member());
        } catch (AuthenticationException invalid) {
            throw AccountSessions.denied(); // Do not reveal provider response details.
        } catch (org.springframework.web.client.RestClientException outage) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE); // No fallback to a weaker identity.
        }
    }

    private OAuth2AccessTokenResponse.Builder token(OAuth2AuthorizationExchange exchange) {
        var request = exchange.getAuthorizationRequest(); // Spring owns both the challenge and private verifier.
        if (request.getAttribute("code_verifier") == null || !"S256".equals(request.getAdditionalParameters().get("code_challenge_method"))) {
            throw AccountSessions.denied(); // Never simulate a successful flow without PKCE.
        }
        return OAuth2AccessTokenResponse.withToken(UUID.randomUUID().toString())
                .tokenType(OAuth2AccessToken.TokenType.BEARER).expiresIn(60); // No refresh token or client persistence.
    }
}
