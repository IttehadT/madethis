# Phase 2 · Handles and hosted routing

Follow the [build guide](BUILD.md#10-phase-2-handles-lab) to run these examples. Use synthetic accounts on the local installation.

## 2.1 One canonical spelling

Open [HandlePolicy](../backend/src/main/java/org/madethis/platform/claim/HandlePolicy.java) and the [four examples](../backend/src/test/java/org/madethis/platform/claim/HandlePolicyTest.java). Read `public static Optional<String> normalize(String input)` from left to right. Other packages can call it, the class owns it, and the answer contains either one string or nothing.

1. Start with `" Ira-01 "`. The raw limit is 128 Java string units. `strip()` removes padding.
2. The two ends require a letter or number. The middle permits 1–30 letters, numbers or hyphens. Together that makes 3–32. Checking the original spelling stops the Kelvin sign in `Kay` from becoming an ASCII k.
3. Lowercase with `Locale.ROOT`. Look up the complete key in the immutable set. `ADMIN` fails, `admin-2` passes. Applying the rule twice preserves the same key.

**Try it.** What does `" 7-9 "` return? Why check case before the reservation lookup? Can a valid name be taken?

**Answers.** The key is `7-9`. Lowercasing closes the alternate-capitalization loophole. A valid spelling may already belong to someone.

## 2.2 Public search

[Angular](../frontend/src/app/features/home/address-preview.ts) keeps keystrokes local. Enter submits one GET. [The controller](../backend/src/main/java/org/madethis/platform/claim/ClaimController.java) rejects repeated values. [The service](../backend/src/main/java/org/madethis/platform/claim/ClaimService.java) normalizes the spelling. [The query](../backend/src/main/java/org/madethis/platform/claim/ClaimRepository.java) uses `NOT EXISTS` to answer a yes/no question without retrieving the owner. [V6](../backend/src/main/resources/db/migration/V6__handle_registry.sql) creates that indexed registry before the first claim.

Try searching for `Held-01` in [the test](../backend/src/test/java/org/madethis/platform/claim/HandleSearchTest.java). Its temporary row makes the result valid and unavailable. The test transaction rolls back after the assertion. On the real form, editing cancels a pending request so a slow response cannot describe the wrong name.

**Try it.** Why does search use GET? What does 429 mean? Why can the result change?

**Answers.** It reads without assigning ownership. The search budget is exhausted. Another person can claim a name between the read and the write.

## 2.3 Competing claims

Start at [ClaimTest](../backend/src/test/java/org/madethis/platform/claim/ClaimTest.java). Each worker supplies a different authenticated session, an origin and a CSRF proof. The barrier is a meeting point that holds the workers until all 50 are ready. They still share a pool of five database connections.

Inside [claim](../backend/src/main/java/org/madethis/platform/claim/ClaimService.java), the account check locks the verified user row. A conditional update reserves one attempt. Expected refusals consume one of five attempts in a UTC hour. Unexpected errors roll back the transaction. The spelling goes through the same policy as search. PostgreSQL [ignores a conflicting insert](https://www.postgresql.org/docs/18/sql-insert.html). The affected row count distinguishes the winner. [V7](../backend/src/main/resources/db/migration/V7__claim_limits.sql) adds a separate index for one owned record per person.

**Try it.** Which index arbitrates the 50 requests? Which one protects two tabs of one account? Where does the owner ID come from?

**Answers.** The unique handle key, the unique owner index and the authenticated principal, respectively.

## 2.4 The owner dashboard

Open [the dashboard](../frontend/src/app/features/account/handle-dashboard.ts) beside [the browser lab](../frontend/e2e/handles.lab.ts). A signal stores the latest response. At startup `null` means loading. A successful response with `website: null` and `claimAfter: null` lets this account choose a name. The template distinguishes those states to prevent a premature claim.

Search, continue to sign-in and verify an account. The browser may fill the form from tab storage. The server ignores any proposed owner. Only the button sends the POST with CSRF proof. A 201 shows the address. A 409 triggers a fresh read so another tab's successful claim becomes visible. The public address comes from the installation. No CV is published.

**Try it.** What happens if browser storage is disabled? Why read again after a conflict? Why is a known handle insufficient to manage it?

**Answers.** Type the name manually. The other tab may already have won. Every private query filters by the authenticated owner.

## 2.5 Public host isolation

Read [the gateway](../infra/nginx.conf.template) from the wildcard block to [the Spring guard](../backend/src/main/java/org/madethis/platform/config/BrowserSessionFilter.java). [Nginx wildcard matching](https://nginx.org/en/docs/http/server_names.html) can cover several labels. Removing one label and comparing the remaining parent with the configured domain rejects a nested prefix.

For `ira.profiles.test:8080`, only a root read reaches the public handler. Nginx strips cookies and authorization. Spring rejects alternate forwarded hosts, checks the exact suffix and validates `ira`. Its request attribute cannot be set from the query string. The database answers whether an active user has an active hosted claim. A constant HTML response contains no name, email or draft. [Repeat the check](BUILD.md#native-wildcard-check).

**Try it.** What happens to `extra.ira`? Why check the user's state? Can an unpublished website read account settings?

**Answers.** The gateway rejects the nested name. Suspension must immediately hide the page. The public host has no dashboard or API route.

## 2.6 Confirmed release

Use the [two-browser exercise](BUILD.md#native-wildcard-check) with synthetic data. On a disposable account, confirm your identity in **Security check**. Select **Release name**, read the consequences, and enter the exact canonical name. Cancel first to see that nothing changes. A real confirmation cannot be undone. Never test on a name you want to keep.

[The release service](../backend/src/main/java/org/madethis/platform/dns/DnsService.java) locks the active account, rechecks the grant and requires a credential check within five minutes. A login alone leaves that second proof absent. The [release query](../backend/src/main/java/org/madethis/platform/claim/ClaimRepository.java) matches both owner and name. Read `WITH released AS (... RETURNING hold_until)` as a temporary result containing the deadline of the row just changed. Only that result can start the account cooldown. A failed write rolls back both changes.

| Database state | Effect |
| --- | --- |
| Active, hosted, no provider resources | Confirmation detaches the owner, removes the public page and starts both waits. |
| An account with future `claim_after` | The former owner cannot claim any name yet. [V8](../backend/src/main/resources/db/migration/V8__claim_cooldown.sql) stores this separately. |
| Held spelling | Nobody can claim that name before `hold_until`. After expiry, a new claim receives a new ID. |
| Cleanup pending or retired | A timeout alone can never free the name. See [verified DNS cleanup](DNS.md). Mail activation follows in Phase 6. |

[The tests](../backend/src/test/java/org/madethis/platform/claim/ClaimTest.java) expire just the account deadline first. The former owner claims another name while the first stays blocked. Next, expiring the name hold lets another account claim the original spelling. Only the isolated test database uses this time shortcut.

**Try it.** Why ask for the exact name? Why is the account deadline separate? Can a second browser reuse the first browser's identity check?

**Answers.** An old form must match the current claim. The ownerless hold protects one spelling while the account cooldown protects every spelling. The extra identity proof belongs to one grant.
