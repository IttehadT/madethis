-- The name index in V6 protects one spelling. This index protects one owner.
-- The allowed lifecycle states in V6 require an owner until cleanup finishes.
-- Unowned holds and retired names do not count against a former owner's limit.
-- Each account also has a small hourly budget, independent of network peers.
-- Keeping one counter on the user row bounds storage and serializes changes.
-- UTC hours are stored as epoch hour numbers, independent of display timezone.
-- No rejected name or request history is retained here.
CREATE UNIQUE INDEX handles_one_owner ON platform.handles(user_id)
    WHERE user_id IS NOT NULL; -- PostgreSQL enforces uniqueness on every owned row.

ALTER TABLE platform.users
    ADD COLUMN claim_hour bigint, -- Null until this account's first attempt.
    ADD COLUMN claim_attempts smallint NOT NULL DEFAULT 0 CHECK (claim_attempts BETWEEN 0 AND 5);
