-- A request can wait for one human decision for at most five minutes.
-- The random ID names one immutable destination, handle revision and connection.
-- The foreign keys bind it to the original consent and the original claim.
-- Deleting either parent safely discards the proposal without starting work.
-- Store the installation's existing zone ID instead of a generated platform URL.
-- One pending request per handle prevents an unbounded queue or silent replacement.
-- Only the browser decision transaction can move this into the DNS job table.
CREATE TABLE platform.mcp_dns_requests (
    id uuid PRIMARY KEY,
    connection uuid NOT NULL REFERENCES oauth2_authorization(connection) ON DELETE CASCADE,
    handle_id uuid NOT NULL UNIQUE REFERENCES platform.handles(id) ON DELETE CASCADE,
    revision bigint NOT NULL CHECK (revision>0),
    scope uuid NOT NULL,
    destination text NOT NULL CHECK (length(destination) BETWEEN 1 AND 253),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    expires_at timestamptz NOT NULL CHECK (expires_at<=created_at+interval '5 minutes')
);
CREATE INDEX mcp_dns_connection ON platform.mcp_dns_requests(connection);
CREATE INDEX mcp_dns_expiry ON platform.mcp_dns_requests(expires_at);
