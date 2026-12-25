/*
 * This local OpenID Connect issuer creates a signed identity token for a test user.
 * Nimbus generates an ephemeral key pair when the development process starts.
 * The signing key stays in memory. Verification uses the matching public key only.
 * The decoder checks the issuer, audience, expiration and required identity claims.
 * Spring's OIDC provider also verifies the nonce against the initiating login.
 * A token signed for another application or another session must fail.
 * Production never constructs this issuer and must use Google's real discovery data.
 */
package org.madethis.platform.auth; // The fixture never exposes an HTTP signing endpoint.

import java.time.Instant; // Define a short signed validity window.
import java.util.List; // Restrict the audience to one local client.
import java.util.Map; // Provide the standard id_token response parameter.

import com.nimbusds.jose.JOSEException; // Key generation may fail during startup.
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator; // Library-managed ephemeral development key.
import com.nimbusds.jose.jwk.source.ImmutableJWKSet; // Give the encoder the one private signing key.
import com.nimbusds.jose.jwk.JWKSet; // Standard signing-key container.
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty; // Exclude this fixture in production.
import org.springframework.security.oauth2.client.oidc.authentication.OidcAuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator; // Run all validation rules.
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse; // Simulated token exchange.
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser; // Verified claims become a transient user.
import org.springframework.security.oauth2.jwt.*; // Spring's supported JWT encoder, decoder and validators.
import org.springframework.stereotype.Component; // Reuse a single issuer per local application.

@Component
@ConditionalOnProperty(name = "APP_ENV", havingValue = "local")
class GoogleIdentity {
    private static final String ISSUER = "https://accounts.invalid"; // Reserved local issuer, never fetched.
    private final JwtEncoder encoder; // Holds access to the temporary signing key.
    private final NimbusJwtDecoder decoder; // Accept only signatures from this test issuer.

    GoogleIdentity() throws JOSEException {
        var key = new RSAKeyGenerator(2048).keyID("local-oidc").generate(); // A new fixture key per process.
        encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        decoder = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build(); // Pin the verification key.
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(ISSUER), // Includes time validation.
                new JwtClaimValidator<List<String>>("aud", List.of("local-google")::equals),
                new JwtClaimValidator<Boolean>("email_verified", Boolean.TRUE::equals),
                new JwtClaimValidator<String>("sub", value -> value != null && !value.isBlank() && value.length() <= 255),
                new JwtClaimValidator<String>("email", AccountMailService::validAddress),
                new JwtClaimValidator<Instant>("exp", java.util.Objects::nonNull),
                new JwtClaimValidator<Instant>("iat", time -> time != null && !time.isAfter(Instant.now().plusSeconds(60)))));
    }

    String issue(String nonce) {
        return sign(nonce, "local-google", "google@example.test", true, Instant.now()); // Only a fixed test identity.
    }

    String sign(String nonce, String audience, String email, boolean verified, Instant now) {
        return sign(nonce, audience, email, verified, now, "local-google-subject");
    }

    private String sign(String nonce, String audience, String email, boolean verified, Instant now, String subject) {
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject(subject)
                .audience(List.of(audience)).issuedAt(now).expiresAt(now.plusSeconds(120))
                .claim("nonce", nonce).claim("email", email).claim("email_verified", verified).build();
        return encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue(); // Never persist or log this token.
    }

    OidcAuthorizationCodeAuthenticationProvider provider(OAuth2AccessTokenResponse.Builder token, String nonce, boolean alternate) {
        var oidc = new OidcAuthorizationCodeAuthenticationProvider(
                grant -> token.additionalParameters(Map.of("id_token", alternate
                        ? sign(nonce, "local-google", "google-two@example.test", true, Instant.now(), "local-google-two")
                        : issue(nonce))).build(), // Only two fixed local identities can be selected.
                user -> new DefaultOidcUser(List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                        "OIDC_USER")), user.getIdToken())); // Only a validated ID token reaches this callback.
        oidc.setJwtDecoderFactory(client -> decoder); // Avoid network discovery during local verification.
        return oidc; // Spring checks the nonce against its own request before accepting the user.
    }
}
