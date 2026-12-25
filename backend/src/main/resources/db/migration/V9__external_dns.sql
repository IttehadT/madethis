-- The owner can change one desired route while a provider is slow.
-- Reuse the handle UUID as the job key to bound the queue by active claims.
-- A revision identifies the intent. A lease identifies one attempt at it.
-- Keep verified provider observations separate from unverified requests.
-- Reserve the larger of the old and proposed record counts until readback.
-- A single inventory row serializes admissions for this installation's zone.
-- An absent or stale inventory blocks additions and never blocks cleanup.
CREATE TABLE platform.dns_inventory (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton), -- Exactly one row can be current.
    scope uuid NOT NULL, -- Binds the inventory to the active provider installation.
    capacity integer NOT NULL CHECK (capacity BETWEEN 0 AND 150), -- Already excludes headroom and system records.
    checked_at timestamptz NOT NULL DEFAULT now() -- Force a refresh after an outage.
);

CREATE TABLE platform.dns_jobs (
    handle_id uuid PRIMARY KEY REFERENCES platform.handles(id), -- A claim cannot disappear during cleanup.
    scope uuid NOT NULL, -- Never replay changes against a different zone.
    revision bigint NOT NULL CHECK (revision > 1), -- The initial hosted claim starts at one.
    action text NOT NULL CHECK (action IN ('EXTERNAL','HOSTED','RELEASE','SUSPEND')),
    target jsonb, -- Typed target fields only. Rebuild the owner name from the handle.
    observed jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(observed)='array' AND jsonb_array_length(observed)<=3),
    reserved smallint NOT NULL CHECK (reserved BETWEEN 0 AND 3),
    state text NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','ACCEPTED','ACTIVE','FAILED')),
    attempts smallint NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5), -- Never retry a failing revision forever.
    due timestamptz NOT NULL DEFAULT now(), -- Delay retries without keeping a Java thread asleep.
    lease uuid, -- A new worker replaces this token after expiry.
    lease_until timestamptz,
    error text CHECK (length(error)<=48), -- Store a short reason code only.
    CHECK ((lease IS NULL) = (lease_until IS NULL)),
    CHECK ((action='EXTERNAL') = (target IS NOT NULL)),
    CHECK (action<>'EXTERNAL' OR (reserved>0 AND jsonb_typeof(target)='object'))
);
-- Prioritize withdrawals and scan only work that can still run.
CREATE INDEX dns_due ON platform.dns_jobs ((action='EXTERNAL'),due) WHERE state<>'FAILED';
