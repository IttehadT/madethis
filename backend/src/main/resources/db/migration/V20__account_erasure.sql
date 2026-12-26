-- An opaque deletion marker outlives the account and any recoverable backup.
-- There is deliberately no FK to users because successful erasure removes that row.
-- While cleanup runs, a suspended account shell holds the foreign keys together.
-- Never keep an email address or a credential in this marker.
-- A suspended owner cannot evade a takedown by deleting and claiming the name again.
-- Preserve that restriction separately from the fact that mail was once active.
CREATE TABLE platform.deletions (
    owner_id uuid PRIMARY KEY,
    requested_at timestamptz NOT NULL DEFAULT statement_timestamp()
);
CREATE INDEX deletion_expiry ON platform.deletions(requested_at);
ALTER TABLE platform.handles ADD COLUMN blocked boolean NOT NULL DEFAULT false;
