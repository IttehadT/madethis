-- Store one canonical name per row so public search needs only an indexed lookup.
-- The registration key is independent of the configured domain.
-- The owner is private. Public responses must never select that column.
-- The primary key identifies this particular claim even after a name is recycled.
-- Cleanup and holds keep the unique name occupied after the owner lets go.
-- Only the held state has an expiry. A retired name can never expire.
-- The next migration adds the per-owner limit before any claim endpoint opens.
CREATE TABLE platform.handles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), -- A new claim gets a new identity.
    handle varchar(32) COLLATE "C" NOT NULL UNIQUE, -- Case-sensitive ASCII comparison and a unique index.
    user_id uuid REFERENCES platform.users(id), -- An owner must exist. Deletion requires cleanup first.
    status varchar(12) NOT NULL DEFAULT 'ACTIVE', -- New hosted claims take effect immediately.
    desired_mode varchar(8) NOT NULL DEFAULT 'HOSTED' CHECK (desired_mode IN ('HOSTED','EXTERNAL')),
    applied_mode varchar(8) NOT NULL DEFAULT 'HOSTED' CHECK (applied_mode IN ('HOSTED','EXTERNAL')),
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0), -- Distinguish later changes to the same claim.
    hold_until timestamptz, -- Only a completed temporary hold has an end time.
    -- Defend the storage format even when a write comes from outside the application.
    CONSTRAINT canonical_label CHECK (handle ~ '^[a-z0-9][a-z0-9-]{1,30}[a-z0-9]$' AND handle NOT LIKE 'xn--%'),
    -- Each branch specifies both ownership and time so inconsistent combinations are impossible.
    CONSTRAINT handle_state CHECK (
        (status IN ('ACTIVE','SUSPENDED','CLEANUP') AND user_id IS NOT NULL AND hold_until IS NULL)
        OR (status = 'HELD' AND user_id IS NULL AND hold_until IS NOT NULL)
        OR (status = 'RETIRED' AND user_id IS NULL AND hold_until IS NULL)
    )
);
