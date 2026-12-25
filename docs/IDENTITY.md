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
