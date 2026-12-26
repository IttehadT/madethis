# Operational preparation

Use the [command guide](BUILD.md#14-operations-lab) for the exact local checks. Live operations remain subject to the [release gate](OPERATIONS.md#7-release-gate).

## 8.1 Review reported handles

At [/account/report](http://127.0.0.1:4200/account/report) guests send a name and category. The browser presents the usual request proof. Five submissions per peer per minute have a separate budget. A valid request gets 202 even for an unknown name. [ReviewStore](../backend/src/main/java/org/madethis/platform/operations/ReviewStore.java) merges repeats. The queue holds up to three categories per claim. Reports expire after 90 days. Suspension persists until an explicit decision.

**Operator example only.** Use a private psql session as the database owner from the repository root. Verify the intended active account and its UUID out of band first. For production require a strongly protected login and keep the application database role read-only on `platform.user_roles`. Replace the UUID and use exactly one action. The same transaction with `REVOKE ADMIN` removes privilege. Both decisions terminate the target's sessions and OAuth grants. The example was exercised with synthetic data in the [test](../backend/src/test/java/org/madethis/platform/operations/SafetyTest.java). No administrator was created in the preview.

```sql
BEGIN;
SET LOCAL madethis.admin_id = '00000000-0000-0000-0000-000000000000';
SET LOCAL madethis.admin_action = 'GRANT ADMIN';
\i infra/scripts/admin.sql
COMMIT;
```

Sign in again, confirm identity in Settings and open [/account/moderation](http://127.0.0.1:4200/account/moderation). Review twenty cases at a time. Suspend to withdraw mail and DNS, dismiss an unsubstantiated report or restore the current revision after cleanup. A 409 means refresh and check provider work. Restoration leaves the site unpublished and forwarding disabled. The screen exposes only claims and categories. Suspension applies to the handle. The specification keeps the owner's private account accessible.

**Review.** Why use a UUID? The spelling may be reused. What does 202 reveal about ownership? Nothing. Can removing a report restore a suspended name? No.

**Evidence** — 21 backend checks passed, including real operator SQL, revocation, admin privacy, DNS withdrawal, blocked restoration and replay. Angular lint and build passed.
