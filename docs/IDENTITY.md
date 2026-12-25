# Phase 1 learning lab

Follow each request from the screen to PostgreSQL. Use only disposable addresses ending in `@example.test`. The [build guide](BUILD.md#account-mail-checks) covers startup, tests and the private preview. Keep link fragments, passwords and cookies out of shared screenshots.

## 1.4 Email ownership and passwords

**Try it.** Open [Sign up](http://127.0.0.1:4200/account/signup). Enter a fresh test address. Read the local inbox with the PowerShell command in the build guide. Open the link, close the page and reopen it. Choose a passphrase of 12–128 characters and confirm. Reopening a spent link and submitting it again should fail.

**Trace one request.** [Angular](../frontend/src/app/features/account/account-api.ts) obtains a CSRF proof. [AccountController](../backend/src/main/java/org/madethis/platform/auth/AccountController.java) maps the JSON email to an `Address` record. [RegistrationService](../backend/src/main/java/org/madethis/platform/auth/RegistrationService.java) queues the lookup and returns HTTP 202. A pending account has no password. This way the mailbox owner chooses the credential, even if another person initiated signup. Resend requests reuse an eligible pending account.

Opening a link transfers its fragment to memory and removes it from history. Only pressing **Verify email** submits the token and password. [PasswordPolicy](../backend/src/main/java/org/madethis/platform/auth/PasswordPolicy.java) checks the length and runs Spring Argon2id outside the transaction. Two permits bound simultaneous hashes. Each uses a fresh salt, 19 MiB, two iterations and one lane. See the [OWASP password storage guidance](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html). Production hardware still needs a benchmark.

**Read the Java.** In `transactions.executeWithoutResult(tx -> { ... })` the arrow supplies a block of work. Spring commits it together or rolls it back if an exception escapes. `orElseThrow` stops the work when no valid owner exists. [AccountRepository](../backend/src/main/java/org/madethis/platform/auth/AccountRepository.java) activates the pending user and invalidates other links in that same transaction.

**Check yourself**

1. Why can a mail scanner open the link safely? A page read never submits the confirmation.
2. Why does an invalid password leave the proof usable? The length check runs before consumption.
3. What does 202 prove? Only that the request entered a bounded, in-memory queue. A restart can drop queued work. Request another link if necessary.

Follow the [integration tests](../backend/src/test/java/org/madethis/platform/auth/AccountFlowTest.java) and [browser test](../frontend/e2e/identity.spec.ts).

## 1.5 Sessions and recovery

**Try it.** Visit [Sign in](http://127.0.0.1:4200/account/login) with your verified account. Keep settings open. In a private window use **Forgot your password?** and open the captured reset link there. Set a new password. Reload the first window. Access should be denied until you sign in again.

**Trace one sign-in.** [PasswordPolicy](../backend/src/main/java/org/madethis/platform/auth/PasswordPolicy.java) runs a comparison even for an unknown account. [AccountSessions](../backend/src/main/java/org/madethis/platform/auth/AccountSessions.java) locks the active row after checking the hash and verifies the row version has not changed. A concurrent password reset increments that version. A stale password check cannot log someone in after the reset. The server changes the cookie ID, clears the earlier CSRF proof and saves the authenticated principal with Spring Security. See the [Spring session guide](https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html).

**Read the SQL.** [V4](../backend/src/main/resources/db/migration/V4__account_access.sql) adds revocable grants. The cookie identifies a private server session. Its principal holds a user ID and a grant ID. [AccessRepository.touch](../backend/src/main/java/org/madethis/platform/auth/AccessRepository.java) checks ownership, account state, last use and absolute expiry in one update. A revoked grant updates zero rows. Logout ends one session. A reset atomically changes the password, spends outstanding links and deletes every grant. The MCP test uses a database fixture. Phase 7 must bind the transport to these grants.

**Check yourself**

1. Why rotate the cookie ID? An ID known before sign-in must never be able to resume the authenticated session.
2. Why does a reset work across devices? The server consults the same grant table on the next private request from each device.
3. Why is recovery available immediately after signup? Each mail purpose has its own address cooldown. Peer and installation limits still apply.

## 1.6 GitHub identity

**Try it.** Select **Continue with GitHub** on the local sign-in screen. First cancel and confirm you remain signed out. Then approve the shared synthetic identity. Sign out and repeat. The same provider subject should return to the same account. Never store private data in a shared demonstration account.

**Trace one callback.** [LocalAuthorization](../backend/src/main/java/org/madethis/platform/auth/LocalAuthorization.java) uses Spring to prepare an authorization request. Think of `state` as a random reference to the browser's current request. PKCE binds a code to a private verifier kept by the client. Our simulator uses a one-use code and a five-minute session-bound request. It exercises the Spring client and checks for PKCE parameters locally. It simulates the issuer, redirect and token service. A real provider's code exchange, PKCE enforcement and consent screen still need live integration and verification in 8.8.

**Read the Java.** [GitHubIdentity](../backend/src/main/java/org/madethis/platform/auth/GitHubIdentity.java) models the [GitHub email list](https://docs.github.com/en/rest/users/emails). `filter(Email::verified)` keeps verified entries. `max` prefers a primary one. If no verified address is present, this flow stops. The database uses the provider and numeric subject together. A changed public username or email cannot move that identity to another owner.

**Check yourself**

1. Can a new subject use an existing verified email to sign in? No. The owner signs in first and explicitly links the new method.
2. What happens on cancellation? The server removes the pending request without opening a grant.
3. What does a simulated outage prove? The application refuses login and returns a safe failure. Actual GitHub availability and permissions still require the [operator check](OPERATIONS.md#33-login-and-account-mail-setup).

## 1.7 Google identity tokens

**Try it.** Use **Continue with Google** and approve the synthetic account. Observe the same settings page used for email and GitHub. Sign out. Google has no access to this local exercise. The local issuer has its own key pair, generated at startup.

**Trace one token.** [GoogleIdentity](../backend/src/main/java/org/madethis/platform/auth/GoogleIdentity.java) uses Nimbus to sign a short-lived fixture. Spring validates the signature, issuer, audience, lifetime, subject, verified email and nonce. The issuer identifies who signed the token. The audience identifies the client it was intended for. The nonce ties it to this particular request. The `sub` claim supplies the provider's stable identifier. Stored identities include both the provider and subject so equal subject strings from different issuers cannot collide.

**Read the Java.** In `new JwtClaimValidator<Boolean>("email_verified", Boolean.TRUE::equals)` the generic type describes the expected claim. The method reference supplies a predicate that accepts only true. See [Google's OpenID Connect guidance](https://developers.google.com/identity/openid-connect/openid-connect) for the live protocol.

**Check yourself**

1. Is a valid signature enough? No. A signed token issued for another client or another request must be rejected too.
2. Can a second browser finish the first one's approval? No. Its session lacks the original state.
3. What remains for 8.8? Real provider registration, HTTPS callbacks, network token exchange, issuer keys, consent and controlled live verification. The fixture key is never trusted in production.

## 1.8 Account settings

**Try it.** Open [Sign in](http://127.0.0.1:4200/account/login) in two separate browser profiles with one test account. Under **Security check**, repeat an existing credential in one browser. That browser can now manage the account for five minutes. Revoke the other browser and refresh it. Keep all examples synthetic. The provider identities are shared test users.

**Practice linking.** Start with a password account, confirm its current password, select **Use the second local test identity** and link an unused provider identity. Read the approval screen carefully. Sign out and sign in through the same provider with the second identity selected. Recheck the same linked method or use the password, then unlink the provider. If a fixture is already attached elsewhere, the application refuses the link. The dual local identities exist solely for this exercise. A real user must control the provider account.

**Practice a mailbox change.** Request a fresh address in [settings](http://127.0.0.1:4200/account/settings) immediately after reauthentication. Your old address remains active until you open the captured link in the original browser and press **Confirm new email**. The proof expires after 30 minutes and a newer request replaces it. Confirming changes the address, invalidates older recovery links and ends other sessions. A reset or revocation of the initiating session cancels pending changes.

**Read the Java and SQL.** [AccountSettings](../backend/src/main/java/org/madethis/platform/auth/AccountSettings.java) reads the owner from the authenticated principal. `checked(member)` locks the owner row and checks the grant again. Two simultaneous unlink requests therefore see the saved result in sequence. If only one login remains, the second removal fails. [V5](../backend/src/main/resources/db/migration/V5__account_settings.sql) uses a two-column foreign key to bind each email change to a grant and its actual owner. [Settings](../frontend/src/app/features/account/settings.ts) updates its display by reading the server again after a successful save.

**Check yourself**

1. Why require a new proof when you are already signed in? An unattended browser alone should not be sufficient to add another login.
2. Can a different browser for the same user confirm the new address? No. The stored grant must match the initiating browser too.
3. Why can a user see a grant ID but never a session cookie in the device list? The ID selects a revocation target. Only the cookie and matching live server state can authenticate the request.

## Walkthrough for review

Follow the [build guide](BUILD.md#9-phase-1-identity-lab). Start with an empty private window, keep the local backend running while reading email, and complete the exercises in order. The UI uses the real Spring and PostgreSQL account flows. Provider approvals and mail delivery stay local. To read the HTTP contracts, start with [OpenAPI](openapi.json). Use only the current installation's browser origin. Never paste a private link or credential into chat.
