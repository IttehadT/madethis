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
