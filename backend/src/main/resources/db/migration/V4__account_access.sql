/*
 * A browser cookie identifies an in-memory Tomcat session.
 * Each authenticated session also needs a live grant belonging to its owner.
 * The grant id can be shown in settings because it cannot authenticate anyone.
 * Password recovery deletes every grant, including future MCP authorizations.
 * The MCP authorization server must check its grant on every use in Phase 7.
 * Dead sessions are excluded by their last activity and absolute expiry.
 * This table contains neither bearer tokens nor browser cookie values.
 */
CREATE TABLE platform.access_grants (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), -- A public revocation handle.
    user_id uuid NOT NULL REFERENCES platform.users(id) ON DELETE CASCADE,
    kind varchar(8) NOT NULL CHECK (kind IN ('BROWSER', 'MCP')),
    method varchar(64) NOT NULL, -- How the person authenticated.
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    last_seen timestamptz NOT NULL DEFAULT statement_timestamp(),
    reauthenticated_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    expires_at timestamptz NOT NULL DEFAULT statement_timestamp() + interval '168 hours',
    CHECK (expires_at > created_at)
);

-- Owner-first access supports bounded listings and atomic account-wide revocation.
CREATE INDEX access_grants_owner_idx ON platform.access_grants(user_id, kind, created_at);
CREATE INDEX access_grants_expiry_idx ON platform.access_grants(expires_at);
CREATE INDEX users_pending_email_idx ON platform.users(email_normalized, created_at DESC)
    WHERE status = 'PENDING'; -- Resend should avoid scanning every user.
