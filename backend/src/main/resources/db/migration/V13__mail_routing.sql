-- Simulated provider rows are distinct from application state.
-- They survive a local restart and let us test partial work and collisions.
-- A local verification needs an explicit click on the simulator.
-- No production adapter reads these rows.
CREATE TABLE platform.local_routes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    kind text NOT NULL CHECK (kind IN ('RULE','DESTINATION')),
    address varchar(254) NOT NULL,
    marker varchar(80) NOT NULL,
    verified boolean NOT NULL DEFAULT false,
    UNIQUE(kind,address)
);
-- Reserve both a rule and a destination before contacting a provider.
CREATE TABLE platform.routing_capacity (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    scope uuid NOT NULL,
    capacity integer NOT NULL CHECK (capacity BETWEEN 0 AND 150),
    inspected_at timestamptz NOT NULL DEFAULT now()
);
-- One failure must never be mistaken for an invitation to send another verification.
ALTER TABLE platform.email_aliases ADD COLUMN attempted boolean NOT NULL DEFAULT false;
