-- One connected client can ask the owner for a single, specific decision.
-- The website key changes after any decision or change in hosting status.
-- Publishing also binds the request to the exact saved draft revision.
-- Withdrawal binds only to the website, so private edits cannot delay removal.
-- Revoking the authorization or deleting the owner discards the question.
-- A unique owner prevents a second client from replacing an unanswered request.
-- The application also checks expiry on consumption, independent of cleanup.
CREATE TABLE platform.mcp_publish_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL UNIQUE REFERENCES platform.users(id) ON DELETE CASCADE,
    connection uuid NOT NULL REFERENCES oauth2_authorization(connection) ON DELETE CASCADE,
    publication_key uuid NOT NULL,
    publish boolean NOT NULL,
    revision bigint,
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    expires_at timestamptz NOT NULL DEFAULT statement_timestamp()+interval '5 minutes',
    CHECK (expires_at<=created_at+interval '5 minutes'),
    CHECK (CASE WHEN publish THEN revision IS NOT NULL AND revision>0 ELSE revision IS NULL END)
);
CREATE INDEX publish_connection ON platform.mcp_publish_requests(connection);
CREATE INDEX publish_expiry ON platform.mcp_publish_requests(expires_at);
