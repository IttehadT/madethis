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

## 8.2 Export and erase an account

In Settings, confirm your identity and choose **Download my data**. [PrivacyStore](../backend/src/main/java/org/madethis/platform/operations/PrivacyStore.java) uses one database snapshot and explicit fields. The JSON includes the current email, linked methods, website, DNS target, forwarding setup and retained messages. Keep downloads private. Message storage is bounded to 100 entries and 5 MiB. No provider credentials, session secrets or password hashes belong in the document.

The first delete click asks for confirmation. The second sends only `{"confirmed":true}`. [Privacy](../backend/src/main/java/org/madethis/platform/operations/Privacy.java) rechecks the browser, cancels pending sends, clears messages and credentials, revokes grants and requests withdrawal in one transaction. A suspended shell keeps the provider relationships intact until cleanup finishes. The login address is replaced, and provider details needed for withdrawal remain private. Previously activated mail names and deleted suspended claims remain unavailable. Anonymous quota charges retain their existing expiry rules. A separate UUID marker lasts 90 days or until the cleanup finishes, whichever is later. See [the user notice](../frontend/src/app/features/account/account.html). Final public policy review is still required.

[Recovery replay](../infra/scripts/replay.sql) invalidates restored permissions and holds affected names offline. Run it only through an isolated restore using a newer independently protected [recovery record](../infra/scripts/ledger.sql). Uncertain records stay quarantined for operator reconciliation. Future CV and asset exports arrive with the editor.

**Review.** Why a separate marker? A backup might predate deletion. Does 202 mean all providers finished? No. Why delete tokens immediately? Another browser must lose access before cleanup finishes.

**Evidence** — 127 backend checks passed, including two replays, cross-owner export isolation, marker expiry and deletion during cleanup. Angular lint and build plus the 390 px Edge report, export and deletion lab passed.

## 8.3 Operating limits and alerts

A recent administrator opens **Review reports** and refreshes to retrieve [aggregate counters](../backend/src/main/java/org/madethis/platform/operations/Operations.java). Review storage at 80%, 80 daily account notices, uncertain deliveries, open reports, full queues and failed providers. These warnings are visible in the dashboard and do not send email. Health and readiness remain limited to direct loopback probes. [RequestAudit](../backend/src/main/java/org/madethis/platform/operations/RequestAudit.java) emits a server-generated ID on the response and logs a fixed event, status and duration for errors and throttling. Exclude URL, query, request content, headers and exception text from operational logs.

[Migration 21](../backend/src/main/resources/db/migration/V21__operator_controls.sql) adds one controls row. Below is an **operator-only example** in psql. Review current switches and modify only the intended columns. Reversing a hold can resume queued work, so inspect it first. The web role should have SELECT only. These holds close admission independently of provider readiness and cannot turn on a disabled provider.

```sql
SELECT * FROM platform.capacity;
BEGIN;
UPDATE platform.controls SET hold_external=true, hold_send=true WHERE singleton;
COMMIT;
-- After incident review, restore the previous values for those two switches.
```

Use `hold_signup` to stop new registration, `hold_alias` to pause new forwarding setup and `hold_mcp` to pause MCP writes. New external jobs, activations and SMTP submissions check their respective holds at admission and before worker handoff. Removal and recovery remain available. A call already sent to a provider can finish. Queue admission uses the existing database budget lock. The size check pauses new registration and message storage at the configured limit. It estimates PostgreSQL storage and does not reserve disk against concurrent writes. The deployment still needs host monitoring.

**Review.** Does a hold revoke a connection? No. What serializes the last queue slot? A database row lock. What if a mail submission is uncertain? Review the receipt before trying again.

**Evidence** — 131 backend tests passed, including saturation, withheld work, removal during a pause, private alerts and disabled writes. Angular lint and build passed.

## 8.4 Rehearse encrypted recovery

[backup.sh](../infra/scripts/backup.sh) uses a PostgreSQL snapshot to count and dump the same database version. Mail lives in PostgreSQL today. A separate encrypted recovery record captures later removals. The copy omits authorization rows, recovery tokens, sessions, pending changes and operator roles. It carries public metadata and the release ID. Keep a protected copy of any custom branding asset separately. Future media will need a consistent asset snapshot. See the official [pg_dump](https://www.postgresql.org/docs/18/app-pgdump.html), [pg_restore](https://www.postgresql.org/docs/18/app-pgrestore.html) and [GnuPG commands](https://www.gnupg.org/documentation/manuals/gnupg/Operational-GPG-Commands.html).

**Operator example, never run against public data as a test.** On an encrypted staging volume set `PGHOST`, `PGPORT`, `PGUSER`, `PGDATABASE`, protected libpq credentials, absolute `PROJECT_CONFIG_FILE`, private absolute `BACKUP_DIR` and the verified full public fingerprint in `BACKUP_RECIPIENT`. Set `BACKUP_LIMIT_BYTES` below the actual available allowance. The ceiling defaults to 18 GiB. Run `bash infra/scripts/backup.sh` and store its output path and SHA-256 digest in a trusted independent record. Keep private keys separate. The four encrypted files travel together. Do not carry forward private auth settings from the source.

On an isolated recovery machine with the restore key, select a protected `RESTORE_TMP`, set PGHOST to 127.0.0.1 and use a fresh database name. Replace shell variables with verified references. [restore.sh](../infra/scripts/restore.sh) checks both bundles and freshness, verifies the schema version and data counts, applies restrictions and leaves all holds on.

```bash
bash infra/scripts/restore.sh restore_review "$snapshot" "$digest" "$latest" "$latest_digest"
bash infra/scripts/backup.sh --prune
```

Use the newest trusted record, even for a stale snapshot. A ledger older than 24 hours is refused. Reconcile every subsequent deletion and provider record before reopening. Restore makes no live requests and never switches traffic. Login sessions and admin roles need explicit renewal. A failed target must remain isolated. Keep the latest two verified bundles. Prune checks fingerprints and refuses unrecognized directories. Review unverified or overdue copies manually. A capacity refusal requires operator attention. There is no automatic upload, purchase, key provisioning or remote deletion.

**Review.** Why separate the recovery record? The original dump predates later removals. Who holds the private key? The restore operator. What proves recoverability? A real restore followed by checks of both content and restrictions.

**Evidence** — Three isolated PostgreSQL 18.7 restores passed with synthetic data. Missing key, damaged ciphertext, insufficient space and an existing target were refused. Two verified replacements survived pruning. No cloud resources were used.
