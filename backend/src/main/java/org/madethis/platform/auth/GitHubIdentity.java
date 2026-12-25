/*
 * GitHub can hide the email address from the public user profile.
 * Our local authorization server simulates that case with a separate email list.
 * We select a verified primary mailbox or another verified entry.
 * An unverified address cannot establish a new account.
 * The numeric subject remains stable when a person changes a public username.
 * Spring validates the authorization response before calling the profile adapter.
 * Only the stable subject and verified email survive this lookup.
 */
package org.madethis.platform.auth; // Provider data is internal to authentication.

import java.util.Comparator; // Prefer a primary address when several are verified.
import java.util.List; // A bounded synthetic email response.
import java.util.Map; // Only allow the two attributes needed by our account lookup.

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty; // Exclude simulation from production.
import org.springframework.security.oauth2.core.user.DefaultOAuth2User; // Standard Spring user profile.
import org.springframework.security.oauth2.core.user.OAuth2User; // The login provider consumes this interface.
import org.springframework.stereotype.Component; // Injectable test provider.

@Component
@ConditionalOnProperty(name = "APP_ENV", havingValue = "local")
class GitHubIdentity {
    record Email(String email, boolean primary, boolean verified) {} // Mirrors the GitHub email list fields.

    OAuth2User localProfile() {
        // A local fixture has no public email. The separate /user/emails response proves ownership.
        return profile(10001L, List.of(new Email("github@example.test", true, true)));
    }

    OAuth2User alternate() {
        return profile(10002L, List.of(new Email("github-two@example.test", true, true))); // A second test identity.
    }

    static OAuth2User profile(long id, List<Email> emails) {
        if (id <= 0 || emails == null || emails.size() > 100) throw AccountSessions.denied();
        String email = emails.stream().filter(Email::verified) // Never trust a public profile email alone.
                .filter(item -> AccountMailService.validAddress(item.email()))
                .max(Comparator.comparing(Email::primary)).map(Email::email)
                .orElseThrow(AccountSessions::denied); // Ask the user to verify an address first.
        return new DefaultOAuth2User(List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("OAUTH2_USER")),
                Map.of("id", Long.toString(id), "email", email), "id"); // No access token or username stored.
    }
}
