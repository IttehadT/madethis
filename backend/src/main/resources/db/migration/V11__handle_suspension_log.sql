-- Preserve a minimal decision record when an administrator suspends a handle.
-- Store internal IDs and a constrained reason rather than a name or website data.
-- A history row does not confer permission. Always check the current admin grant.
-- The log expires independently, even if the operational claim is removed.
-- The scheduled maintenance pass deletes entries older than ninety days.
CREATE TABLE platform.handle_suspensions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), -- One decision per successful transaction.
    actor uuid NOT NULL, -- Authenticated administrator.
    handle_id uuid NOT NULL, -- Immutable identity of the affected claim.
    reason text NOT NULL CHECK (reason IN ('ABUSE','PHISHING','SPAM')),
    decided_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX suspension_expiry ON platform.handle_suspensions(decided_at); -- Bound retention work.
