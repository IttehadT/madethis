-- Model the local provider independently of the desired action.
-- Each simulated API write commits before the queue hears its result.
-- A restart therefore sees a successful create even if its reply was lost.
-- There is deliberately no cascade from the application job to these rows.
-- Only the local adapter writes them. Production uses a separate remote API.
CREATE TABLE platform.simulated_dns (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), -- An opaque provider identifier.
    scope uuid NOT NULL, -- A second local installation sees its own inventory.
    name varchar(253) NOT NULL, -- The simulator mirrors the external service's full owner.
    type varchar(8) NOT NULL,
    value varchar(254) NOT NULL,
    marker varchar(64) NOT NULL, -- An opaque reference to the originating claim.
    UNIQUE (scope,name,type) -- Detect blind duplicate create attempts in tests.
);
