-- Operator holds can only close existing functionality, never enable a provider.
-- The release role owns this singleton. The application only needs SELECT.
-- Separate admission from removal so a capacity incident does not trap a user.
-- Treat the size ceiling as a circuit breaker, not a disk-space reservation.
-- Queued relay work also has a hard limit enforced under the existing budget lock.
-- The view is shared by operating metrics, signup and mailbox admission.
CREATE TABLE platform.controls (
    singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
    hold_signup boolean NOT NULL DEFAULT false,
    hold_external boolean NOT NULL DEFAULT false,
    hold_alias boolean NOT NULL DEFAULT false,
    hold_send boolean NOT NULL DEFAULT false,
    hold_mcp boolean NOT NULL DEFAULT false,
    max_bytes bigint NOT NULL DEFAULT 8589934592 CHECK(max_bytes BETWEEN 1 AND 8589934592),
    max_queue integer NOT NULL DEFAULT 80 CHECK(max_queue BETWEEN 1 AND 80)
);
INSERT INTO platform.controls DEFAULT VALUES;
CREATE VIEW platform.capacity AS
    SELECT *, pg_database_size(current_database()) AS used_bytes FROM platform.controls;
