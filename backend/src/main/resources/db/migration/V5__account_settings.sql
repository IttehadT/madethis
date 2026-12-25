/*
 * A recent password or linked-provider check unlocks sensitive settings briefly.
 * An ordinary login alone does not satisfy this explicit second check.
 * The proposed address stays separate from the verified login address.
 * Each owner may have only one pending email change at a time.
 * Its proof belongs to the initiating browser grant and expires in thirty minutes.
 * Revoking the browser or resetting a password automatically deletes the request.
 * The existing verified-email index still decides who may confirm a mailbox.
 */
ALTER TABLE platform.access_grants
    ALTER COLUMN reauthenticated_at DROP DEFAULT,
    ALTER COLUMN reauthenticated_at DROP NOT NULL,
    ADD CONSTRAINT access_grants_owner_pair UNIQUE (id,user_id); -- Target for the ownership foreign key.
UPDATE platform.access_grants SET reauthenticated_at = NULL; -- Require a new explicit check.

CREATE TABLE platform.pending_email_changes (
    user_id uuid PRIMARY KEY, -- One replacement at a time, even across browsers.
    grant_id uuid NOT NULL,
    email varchar(254) COLLATE "C" NOT NULL CHECK (email ~ '^[!-~]+$' AND email ~ '^[^@]+@[^@]+$'),
    token_hash bytea UNIQUE NOT NULL CHECK (octet_length(token_hash)=32),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    expires_at timestamptz NOT NULL DEFAULT statement_timestamp() + interval '30 minutes',
    CHECK (expires_at > created_at AND expires_at <= created_at + interval '30 minutes'),
    FOREIGN KEY (grant_id,user_id) REFERENCES platform.access_grants(id,user_id) ON DELETE CASCADE
);
